package io.github.muzachio.moneytrail.imports.internal;

import io.github.muzachio.moneytrail.imports.internal.ColumnMapping.AmountColumns;
import io.github.muzachio.moneytrail.imports.internal.ColumnMapping.Columns;
import io.github.muzachio.moneytrail.imports.internal.ColumnMapping.Sign;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** The tables of V28, which only this module reads and writes. */
@Repository
class ImportStore {

    /** An uploaded file that waits for the person. */
    record StoredImport(
            UUID id,
            UUID accountId,
            byte[] content,
            @Nullable ColumnMapping mapping,
            Instant createdAt) {}

    /** The mapping as {@code jsonb}: flat, with what does not apply left out. */
    private record MappingJson(
            Integer date,
            Integer description,
            @Nullable Integer amount,
            @Nullable Sign moneyOut,
            @Nullable Integer debit,
            @Nullable Integer credit,
            @Nullable Integer category,
            DateFormat dateFormat,
            DecimalSeparator decimalSeparator) {

        static MappingJson of(ColumnMapping mapping) {
            Columns columns = mapping.columns();
            return switch (columns.amount()) {
                case AmountColumns.Signed(int column, Sign moneyOut) ->
                    new MappingJson(
                            columns.date(),
                            columns.description(),
                            column,
                            moneyOut,
                            null,
                            null,
                            columns.category(),
                            mapping.dateFormat(),
                            mapping.decimalSeparator());
                case AmountColumns.DebitAndCredit(int debit, int credit) ->
                    new MappingJson(
                            columns.date(),
                            columns.description(),
                            null,
                            null,
                            debit,
                            credit,
                            columns.category(),
                            mapping.dateFormat(),
                            mapping.decimalSeparator());
            };
        }

        ColumnMapping toMapping() {
            AmountColumns amounts = amount != null
                    ? new AmountColumns.Signed(amount, Objects.requireNonNull(moneyOut))
                    : new AmountColumns.DebitAndCredit(Objects.requireNonNull(debit), Objects.requireNonNull(credit));
            return new ColumnMapping(new Columns(date, description, amounts, category), dateFormat, decimalSeparator);
        }
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    ImportStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    StoredImport insert(UUID userId, UUID accountId, byte[] content, @Nullable ColumnMapping mapping) {
        return jdbc.sql("""
                        INSERT INTO imports (user_id, account_id, content, mapping)
                        VALUES (:userId, :accountId, :content, CAST(:mapping AS jsonb))
                        RETURNING id, account_id, content, mapping::text AS mapping, created_at""")
                .param("userId", userId)
                .param("accountId", accountId)
                .param("content", content)
                .param("mapping", mapping == null ? null : write(mapping), Types.VARCHAR)
                .query(this::stored)
                .single();
    }

    /** Only the user's own: another user's import is not found, as one that does not exist. */
    Optional<StoredImport> find(UUID userId, UUID id) {
        return jdbc.sql("""
                        SELECT id, account_id, content, mapping::text AS mapping, created_at
                        FROM imports WHERE id = :id AND user_id = :userId""")
                .param("id", id)
                .param("userId", userId)
                .query(this::stored)
                .optional();
    }

    void map(UUID id, ColumnMapping mapping) {
        jdbc.sql("UPDATE imports SET mapping = CAST(:mapping AS jsonb) WHERE id = :id")
                .param("mapping", write(mapping))
                .param("id", id)
                .update();
    }

    /** @return whether the user had this import */
    boolean delete(UUID userId, UUID id) {
        return jdbc.sql("DELETE FROM imports WHERE id = :id AND user_id = :userId")
                        .param("id", id)
                        .param("userId", userId)
                        .update()
                > 0;
    }

    /** Uses the database's clock, the one that set {@code created_at}. */
    int deleteOlderThan(Duration age) {
        return jdbc.sql("DELETE FROM imports WHERE created_at < now() - CAST(:age AS interval)")
                .param("age", age.toString())
                .update();
    }

    /** The mapping last used in this account for a file with these column names. */
    Optional<ColumnMapping> rememberedMapping(UUID accountId, String columnsHash) {
        return jdbc.sql("""
                        SELECT mapping::text FROM import_mappings
                        WHERE account_id = :accountId AND header_hash = decode(:hash, 'hex')""")
                .param("accountId", accountId)
                .param("hash", columnsHash)
                .query(String.class)
                .optional()
                .map(this::read);
    }

    void rememberMapping(UUID accountId, String columnsHash, ColumnMapping mapping) {
        jdbc.sql("""
                        INSERT INTO import_mappings (account_id, header_hash, mapping)
                        VALUES (:accountId, decode(:hash, 'hex'), CAST(:mapping AS jsonb))
                        ON CONFLICT (account_id, header_hash) DO UPDATE SET mapping = EXCLUDED.mapping""")
                .param("accountId", accountId)
                .param("hash", columnsHash)
                .param("mapping", write(mapping))
                .update();
    }

    /** The entry each of these rows was recorded as in this account, by the row's hash. */
    Map<String, UUID> importedRows(UUID accountId, Collection<String> rowHashes) {
        return idsByHash("""
                        SELECT encode(row_hash, 'hex') AS hash, entry_id AS id FROM imported_rows
                        WHERE account_id = :owner
                          AND row_hash IN (SELECT decode(hash, 'hex') FROM unnest(:hashes) hash)""", accountId, rowHashes);
    }

    /** The category the person last chose for each of these descriptions, by the description's hash. */
    Map<String, UUID> chosenCategories(UUID userId, Collection<String> descriptionHashes) {
        return idsByHash("""
                        SELECT encode(description_hash, 'hex') AS hash, category_id AS id FROM import_categories
                        WHERE user_id = :owner
                          AND description_hash IN (SELECT decode(hash, 'hex') FROM unnest(:hashes) hash)""", userId, descriptionHashes);
    }

    /** One array parameter, not one parameter per hash: a file has up to 5,000. */
    private Map<String, UUID> idsByHash(String sql, UUID owner, Collection<String> hashes) {
        return jdbc
                .sql(sql)
                .param("owner", owner)
                .param("hashes", hashes.toArray(String[]::new))
                .query((row, rowNumber) -> Map.entry(row.getString("hash"), row.getObject("id", UUID.class)))
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private StoredImport stored(ResultSet row, int rowNumber) throws SQLException {
        String mapping = row.getString("mapping");
        return new StoredImport(
                row.getObject("id", UUID.class),
                row.getObject("account_id", UUID.class),
                row.getBytes("content"),
                mapping == null ? null : read(mapping),
                row.getObject("created_at", OffsetDateTime.class).toInstant());
    }

    private String write(ColumnMapping mapping) {
        return json.writeValueAsString(MappingJson.of(mapping));
    }

    private ColumnMapping read(String mapping) {
        return json.readValue(mapping, MappingJson.class).toMapping();
    }
}
