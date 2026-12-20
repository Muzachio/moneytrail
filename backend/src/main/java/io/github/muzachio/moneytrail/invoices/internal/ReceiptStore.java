package io.github.muzachio.moneytrail.invoices.internal;

import io.github.muzachio.moneytrail.shared.Money;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The {@code receipts} table (V26), which only this module reads and writes. */
@Repository
class ReceiptStore {

    private static final String COLUMNS = """
            id, entry_id, merchant_tax_id, document_type, document_id, atcud, issued_on, tax_minor,
            total_minor, created_at""";

    private final JdbcClient jdbc;

    ReceiptStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** A new receipt's id, taken first: the transaction's origin names it before the row exists. */
    UUID newId() {
        return jdbc.sql("SELECT uuidv7()").query(UUID.class).single();
    }

    /**
     * Holds the user's lock on one document of one merchant until the transaction ends, so two saves
     * of the same receipt at once cannot both find it unrecorded (ADR-0019): the second waits, then
     * reads the first one's receipt once it committed. A unique constraint cannot do it, since a
     * receipt whose transaction was reversed may be recorded again. The document id holds no control
     * characters (the parser refuses them), so the line breaks keep the parts apart; a hash shared
     * with another lock only makes one request wait for the other.
     */
    void lock(UUID userId, String merchantTaxId, String documentId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:document, 0))")
                .param("document", "receipt\n" + userId + "\n" + merchantTaxId + "\n" + documentId)
                .query()
                .singleRow();
    }

    /** The user's receipts of this document, by any transaction, in effect or not. */
    List<UUID> idsOf(UUID userId, String merchantTaxId, String documentId) {
        return jdbc.sql("""
                        SELECT id FROM receipts
                        WHERE user_id = :userId AND merchant_tax_id = :merchantTaxId AND document_id = :documentId
                        ORDER BY id""")
                .param("userId", userId)
                .param("merchantTaxId", merchantTaxId)
                .param("documentId", documentId)
                .query((row, rowNumber) -> row.getObject("id", UUID.class))
                .list();
    }

    StoredReceipt save(UUID id, UUID userId, UUID entryId, Receipt receipt) {
        OffsetDateTime createdAt = jdbc.sql("""
                        INSERT INTO receipts (id, user_id, entry_id, merchant_tax_id, document_type, document_id,
                                              atcud, issued_on, tax_minor, total_minor)
                        VALUES (:id, :userId, :entryId, :merchantTaxId, :documentType, :documentId,
                                :atcud, :issuedOn, :taxMinor, :totalMinor)
                        RETURNING created_at""")
                .param("id", id)
                .param("userId", userId)
                .param("entryId", entryId)
                .param("merchantTaxId", receipt.merchantTaxId())
                .param("documentType", receipt.documentType().code())
                .param("documentId", receipt.documentId())
                .param("atcud", receipt.atcud())
                .param("issuedOn", receipt.date())
                .param("taxMinor", receipt.totalTax().minor())
                .param("totalMinor", receipt.total().minor())
                .query(OffsetDateTime.class)
                .single();
        return new StoredReceipt(id, entryId, receipt, createdAt.toInstant());
    }

    /** Only the user's own: another user's receipt is not found, as one that does not exist. */
    Optional<StoredReceipt> find(UUID userId, UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM receipts WHERE id = :id AND user_id = :userId")
                .param("id", id)
                .param("userId", userId)
                .query(ReceiptStore::stored)
                .optional();
    }

    private static StoredReceipt stored(ResultSet row, int rowNumber) throws SQLException {
        Receipt receipt = new Receipt(
                row.getString("merchant_tax_id"),
                DocumentType.ofCode(row.getString("document_type")).orElseThrow(),
                row.getObject("issued_on", LocalDate.class),
                row.getString("document_id"),
                row.getString("atcud"),
                new Money(row.getLong("tax_minor"), ReceiptQrParser.EUR),
                new Money(row.getLong("total_minor"), ReceiptQrParser.EUR));
        Instant createdAt = row.getObject("created_at", OffsetDateTime.class).toInstant();
        return new StoredReceipt(
                row.getObject("id", UUID.class), row.getObject("entry_id", UUID.class), receipt, createdAt);
    }
}
