package io.github.muzachio.moneytrail.invoices.internal;

import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Each person's memory of the merchants they buy from, in {@code merchants} (V26): never shared,
 * since one person's name for a shop is theirs, and a shared list would tell one person where
 * another shops (ADR-0019).
 */
@Repository
class Merchants {

    /**
     * @param name the description the person last saved one of the merchant's receipts with
     * @param categoryId the category of their last invoice from it; none if they only saved credit
     *     notes
     */
    record Merchant(String name, @Nullable UUID categoryId) {}

    private final JdbcClient jdbc;

    Merchants(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Merchant> find(UUID userId, String taxId) {
        return jdbc.sql("SELECT name, category_id FROM merchants WHERE user_id = :userId AND tax_id = :taxId")
                .param("userId", userId)
                .param("taxId", taxId)
                .query((row, rowNumber) ->
                        new Merchant(row.getString("name"), row.getObject("category_id", UUID.class)))
                .optional();
    }

    /**
     * Remembers the name, and the category unless it is null: a credit note's category, usually
     * Refunds, says nothing about what the shop sells, and would take the place of the one the next
     * invoice should start from. Two receipts of one merchant saved at once both get here; the
     * second waits for the first's row and then updates it.
     */
    void remember(UUID userId, String taxId, String name, @Nullable UUID categoryId) {
        jdbc.sql("""
                        INSERT INTO merchants (user_id, tax_id, name, category_id)
                        VALUES (:userId, :taxId, :name, :categoryId)
                        ON CONFLICT (user_id, tax_id) DO UPDATE
                        SET name = EXCLUDED.name,
                            category_id = coalesce(EXCLUDED.category_id, merchants.category_id),
                            updated_at = now()""")
                .param("userId", userId)
                .param("taxId", taxId)
                .param("name", name)
                .param("categoryId", categoryId)
                .update();
    }
}
