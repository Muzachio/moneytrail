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
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** The tables of V28 and V30, which only this module reads and writes. */
@Repository
class ImportStore {

    enum Status {
        /** For the person to map its columns, choose the rows and confirm. */
        WAITING,
        /** Confirmed; the listener has not finished. */
        RECORDING,
        /** The file is gone and the report stays. */
        RECORDED,
        /** Confirmed, but a row was refused, so nothing was recorded: waiting again. */
        FAILED
    }

    /** How many rows were recorded, and why each of the others was not. Together, all of them. */
    record Report(int recorded, int importedBefore, int leftOut, int unreadable) {}

    /** The row that {@code personal} refused, and its code. */
    record Failure(int line, String code) {}

    /**
     * An import as stored.
     *
     * @param content the file, null once recorded
     * @param choices what the person confirmed, while it is recording or after it failed
     */
    record StoredImport(
            UUID id,
            UUID userId,
            UUID accountId,
            Status status,
            byte @Nullable [] content,
            @Nullable ColumnMapping mapping,
            List<RowChoice> choices,
            @Nullable Report report,
            @Nullable Failure failure,
            Instant createdAt) {

        /** Whether the person can still map, confirm or discard it. */
        boolean waiting() {
            return status == Status.WAITING || status == Status.FAILED;
        }

        byte[] file() {
            return Objects.requireNonNull(content, "A recorded import has no file");
        }

        ColumnMapping confirmedMapping() {
            return Objects.requireNonNull(mapping, "An import without a mapping cannot be confirmed");
        }
    }

    private static final String COLUMNS = """
            id, user_id, account_id, status, content, mapping::text AS mapping, choices::text AS choices,
            recorded, imported_before, left_out, unreadable, failed_line, failure_code, created_at""";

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
                        RETURNING """ + " " + COLUMNS)
                .param("userId", userId)
                .param("accountId", accountId)
                .param("content", content)
                .param("mapping", mapping == null ? null : write(mapping), Types.VARCHAR)
                .query(this::stored)
                .single();
    }

    /** Only the user's own: another user's import is not found, as one that does not exist. */
    Optional<StoredImport> find(UUID userId, UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM imports WHERE id = :id AND user_id = :userId")
                .param("id", id)
                .param("userId", userId)
                .query(this::stored)
                .optional();
    }

    /** As {@link #find}, holding the import's lock until the transaction ends. */
    Optional<StoredImport> lock(UUID userId, UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM imports WHERE id = :id AND user_id = :userId FOR UPDATE")
                .param("id", id)
                .param("userId", userId)
                .query(this::stored)
                .optional();
    }

    /** For the listener, which has no person to check: the import was theirs when they confirmed it. */
    Optional<StoredImport> lock(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM imports WHERE id = :id FOR UPDATE")
                .param("id", id)
                .query(this::stored)
                .optional();
    }

    /** Whatever was confirmed before and failed was chosen from the rows of another mapping. */
    void map(UUID id, ColumnMapping mapping) {
        jdbc.sql("""
                        UPDATE imports
                        SET mapping = CAST(:mapping AS jsonb), status = 'WAITING', choices = NULL,
                            failed_line = NULL, failure_code = NULL
                        WHERE id = :id""").param("mapping", write(mapping)).param("id", id).update();
    }

    void confirm(UUID id, List<RowChoice> choices) {
        jdbc.sql("""
                        UPDATE imports
                        SET status = 'RECORDING', choices = CAST(:choices AS jsonb),
                            failed_line = NULL, failure_code = NULL
                        WHERE id = :id""")
                .param("choices", json.writeValueAsString(choices))
                .param("id", id)
                .update();
    }

    /** Only one still recording: a second delivery of the event may have recorded it meanwhile. */
    void fail(UUID id, Failure failure) {
        jdbc.sql("""
                        UPDATE imports SET status = 'FAILED', failed_line = :line, failure_code = :code
                        WHERE id = :id AND status = 'RECORDING'""")
                .param("line", failure.line())
                .param("code", failure.code())
                .param("id", id)
                .update();
    }

    /** Deletes the file, its mapping and the choices, and leaves the report. */
    void recorded(UUID id, Report report) {
        jdbc.sql("""
                        UPDATE imports
                        SET status = 'RECORDED', content = NULL, mapping = NULL, choices = NULL,
                            recorded = :recorded, imported_before = :importedBefore, left_out = :leftOut,
                            unreadable = :unreadable
                        WHERE id = :id""")
                .param("recorded", report.recorded())
                .param("importedBefore", report.importedBefore())
                .param("leftOut", report.leftOut())
                .param("unreadable", report.unreadable())
                .param("id", id)
                .update();
    }

    void delete(UUID id) {
        jdbc.sql("DELETE FROM imports WHERE id = :id").param("id", id).update();
    }

    /** Uses the database's clock, the one that set {@code created_at}. */
    int deleteUnrecordedOlderThan(Duration age) {
        return jdbc.sql("""
                        DELETE FROM imports
                        WHERE status <> 'RECORDED' AND created_at < now() - CAST(:age AS interval)""").param("age", age.toString()).update();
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

    /** One import records into the account at a time; another waits here for its transaction to end. */
    void lockAccount(UUID accountId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:account, 0))")
                .param("account", "import\n" + accountId)
                .query()
                .singleRow();
    }

    /** @param entryIds the entry each row was recorded as, in the rows' order */
    void saveImportedRows(UUID importId, UUID accountId, List<String> rowHashes, List<UUID> entryIds) {
        jdbc.sql("""
                        INSERT INTO imported_rows (account_id, row_hash, import_id, entry_id)
                        SELECT :accountId, decode(hash, 'hex'), :importId, entry_id
                        FROM unnest(:hashes, :entryIds) AS recorded (hash, entry_id)""")
                .param("accountId", accountId)
                .param("importId", importId)
                .param("hashes", rowHashes.toArray(String[]::new))
                .param("entryIds", entryIds.toArray(UUID[]::new))
                .update();
    }

    /** @param categories the category chosen for each description, by the description's hash */
    void rememberCategories(UUID userId, Map<String, UUID> categories) {
        List<Map.Entry<String, UUID>> all = List.copyOf(categories.entrySet());
        jdbc.sql("""
                        INSERT INTO import_categories (user_id, description_hash, category_id)
                        SELECT :userId, decode(hash, 'hex'), category_id
                        FROM unnest(:hashes, :categoryIds) AS chosen (hash, category_id)
                        ON CONFLICT (user_id, description_hash) DO UPDATE SET category_id = EXCLUDED.category_id""")
                .param("userId", userId)
                .param("hashes", all.stream().map(Map.Entry::getKey).toArray(String[]::new))
                .param("categoryIds", all.stream().map(Map.Entry::getValue).toArray(UUID[]::new))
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
        String choices = row.getString("choices");
        Status status = Status.valueOf(row.getString("status"));
        return new StoredImport(
                row.getObject("id", UUID.class),
                row.getObject("user_id", UUID.class),
                row.getObject("account_id", UUID.class),
                status,
                row.getBytes("content"),
                mapping == null ? null : read(mapping),
                choices == null ? List.of() : List.of(json.readValue(choices, RowChoice[].class)),
                status == Status.RECORDED
                        ? new Report(
                                row.getInt("recorded"),
                                row.getInt("imported_before"),
                                row.getInt("left_out"),
                                row.getInt("unreadable"))
                        : null,
                status == Status.FAILED ? new Failure(row.getInt("failed_line"), row.getString("failure_code")) : null,
                row.getObject("created_at", OffsetDateTime.class).toInstant());
    }

    private String write(ColumnMapping mapping) {
        return json.writeValueAsString(MappingJson.of(mapping));
    }

    private ColumnMapping read(String mapping) {
        return json.readValue(mapping, MappingJson.class).toMapping();
    }
}
