package io.github.muzachio.moneytrail.imports.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.jayway.jsonpath.JsonPath;
import io.github.muzachio.moneytrail.ledger.LedgerService;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * POST /v1/imports/{id}/confirm (ADR-0021): the chosen rows are recorded after the response, all or
 * none, each once. Every statement is invented.
 */
class ConfirmImportApiTests extends ImportsIntegrationTest {

    private static final String STATEMENT = """
            Date;Description;Amount
            05-11-2026;Bakery;-1,20
            06-11-2026;Salary;1.500,00
            07-11-2026;To savings;-200,00
            08-11-2026;From savings;50,00
            09-11-2026;Cinema;-7,50
            Total;;1.341,30
            """;

    @Autowired
    private Imports imports;

    @Autowired
    private LedgerService ledger;

    @Test
    void recordsTheChosenRowsAndLeavesTheReport() {
        UUID id = mapped(checking, STATEMENT);

        MvcTestResult confirmed =
                confirm(id, category(2, food), category(3, salary), transfer(4, savings), transfer(5, savings));

        assertThat(confirmed).hasStatus(HttpStatus.ACCEPTED);
        assertThat(confirmed).bodyJson().extractingPath("$.status").isEqualTo("RECORDING");
        assertThat(confirmed).bodyJson().doesNotHavePath("$.rows");
        MvcTestResult recorded = awaitStatus(id, "RECORDED");
        assertThat(recorded)
                .bodyJson()
                .extractingPath("$.report")
                .isEqualTo(Map.of("recorded", 4, "importedBefore", 0, "leftOut", 1, "unreadable", 1));
        assertThat(recorded).bodyJson().doesNotHavePath("$.file");
        assertThat(recorded).bodyJson().doesNotHavePath("$.mapping");
        assertThat(recorded).bodyJson().doesNotHavePath("$.rows");

        String transactions = november();
        assertThat(JsonPath.<List<String>>read(transactions, "$.items[*].description"))
                .containsExactly("From savings", "To savings", "Salary", "Bakery");
        assertThat(JsonPath.<List<String>>read(transactions, "$.items[*].type"))
                .containsExactly("TRANSFER", "TRANSFER", "INCOME", "EXPENSE");
        assertThat(JsonPath.<List<Integer>>read(transactions, "$.items[*].amount.amountMinor"))
                .containsExactly(5000, 20000, 150000, 120);
        assertThat(JsonPath.<List<String>>read(transactions, "$.items[*].origin.kind"))
                .containsExactly("IMPORT", "IMPORT", "IMPORT", "IMPORT");
        assertThat(JsonPath.<List<String>>read(transactions, "$.items[*].origin.sourceId"))
                .containsOnly(id.toString());
        assertThat(balanceOf(checking)).isEqualTo(100000 + 5000 - 20000 + 150000 - 120);
        assertThat(balanceOf(savings)).isEqualTo(100000 - 5000 + 20000);
    }

    /** What stays of the file is a hash of each recorded row, and of its description. */
    @Test
    void deletesTheFileOnceItIsRecorded() {
        UUID id = mapped(checking, STATEMENT);

        confirm(id, category(2, food), transfer(4, savings));
        awaitStatus(id, "RECORDED");

        assertThat(jdbc.sql("""
                        SELECT content IS NULL AND mapping IS NULL AND choices IS NULL FROM imports WHERE id = :id""").param("id", id).query(Boolean.class).single()).isTrue();
        assertThat(jdbc.sql("""
                        SELECT encode(row_hash, 'hex') FROM imported_rows WHERE account_id = :account""").param("account", checking).query(String.class).list())
                .hasSize(2)
                .allMatch(hash -> hash.matches("[0-9a-f]{64}"));
    }

    @Test
    void recordsOnlyTheNewRowsOfAnOverlappingStatement() {
        UUID first = mapped(checking, STATEMENT);
        confirm(first, category(2, food), category(3, salary));
        awaitStatus(first, "RECORDED");

        UUID second = mapped(checking, """
                Date;Description;Amount
                05-11-2026;Bakery;-1,20
                05-11-2026;Bakery;-1,20
                06-11-2026;Salary;1.500,00
                20-11-2026;Bakery;-3,40
                """);

        MvcTestResult review = get(ana, second);
        assertThat(review)
                .bodyJson()
                .extractingPath("$.rows[*].state")
                .as("the second of two equal rows is another transaction")
                .isEqualTo(List.of("IMPORTED_BEFORE", "NEW", "IMPORTED_BEFORE", "NEW"));
        assertThat(review)
                .bodyJson()
                .extractingPath("$.rows[3].categoryId")
                .as("the category chosen for this description in the first import")
                .isEqualTo(food.toString());

        // Line 2 is there as if the review had been open since before the first import.
        confirm(second, category(2, food), category(5, food));
        assertThat(awaitStatus(second, "RECORDED"))
                .bodyJson()
                .extractingPath("$.report")
                .isEqualTo(Map.of("recorded", 1, "importedBefore", 2, "leftOut", 1, "unreadable", 0));
        assertThat(entriesOf(ana)).isEqualTo(3);
    }

    /** Importing the statement again does not undo the person's choice. */
    @Test
    void skipsARowWhoseTransactionWasReversed() {
        String file = "Date;Description;Amount\n05-11-2026;Bakery;-1,20\n";
        UUID first = mapped(checking, file);
        confirm(first, category(2, food));
        awaitStatus(first, "RECORDED");
        String transaction = JsonPath.read(november(), "$.items[0].id");
        assertThat(postJson(ana, "/v1/transactions/" + transaction + "/reverse", "{}"))
                .hasStatus2xxSuccessful();

        assertThat(get(ana, mapped(checking, file)))
                .bodyJson()
                .extractingPath("$.rows[0].state")
                .isEqualTo("IMPORTED_BEFORE");
    }

    /** The outbox delivers at least once: again after it was recorded, and twice at the same time. */
    @Test
    void recordsEachRowOnceWhenTheEventComesAgain() {
        UUID id = mapped(checking, STATEMENT);
        transactions.executeWithoutResult(status -> {
            imports.confirm(ana, id, List.of(new RowChoice(2, food, null), new RowChoice(6, food, null)));
            events.publishEvent(new ImportConfirmed(id));
        });
        awaitStatus(id, "RECORDED");
        transactions.executeWithoutResult(status -> events.publishEvent(new ImportConfirmed(id)));
        awaitNoPublications();

        assertThat(entriesOf(ana)).isEqualTo(2);
        assertThat(get(ana, id)).bodyJson().extractingPath("$.report.recorded").isEqualTo(2);
    }

    /** Refused while confirming, so the person learns it at once, and the import is as it was. */
    @Test
    void refusesAConfirmationThatCouldNotBeRecorded() {
        UUID id = mapped(checking, STATEMENT);
        UUID archived = createAccount(ana, "Old account");
        assertThat(patchJson(ana, "/v1/accounts/" + archived, """
                {"archived": true}""")).hasStatusOk();

        assertProblem(
                confirm(id, category(2, food), transfer(4, archived)),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "account_archived");
        assertProblem(confirm(id, category(2, salary)), HttpStatus.UNPROCESSABLE_CONTENT, "category_kind_mismatch");
        assertProblem(confirm(id, transfer(4, checking)), HttpStatus.BAD_REQUEST, "bad_request");
        assertProblem(
                confirm(id, category(2, food), category(7, food)),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "import_row_not_found");
        assertProblem(confirm(id, category(99, food)), HttpStatus.UNPROCESSABLE_CONTENT, "import_row_not_found");
        assertProblem(confirm(id, category(2, food), transfer(2, savings)), HttpStatus.BAD_REQUEST, "bad_request");
        assertProblem(confirm(id), HttpStatus.BAD_REQUEST, "bad_request");
        assertProblem(confirm(id, """
                {"line": 2}"""), HttpStatus.BAD_REQUEST, "bad_request");
        assertProblem(confirm(id, """
                {"line": 2, "categoryId": "%s", "transferAccountId": "%s"}""".formatted(food, savings)), HttpStatus.BAD_REQUEST, "bad_request");

        assertThat(get(ana, id)).bodyJson().extractingPath("$.status").isEqualTo("WAITING");
        assertThat(entriesOf(ana))
                .as("only the third account's opening balance")
                .isEqualTo(1);
    }

    @Test
    void refusesToConfirmBeforeTheColumnsAreMapped() {
        UUID id = idOf(upload(ana, checking, STATEMENT));

        assertProblem(confirm(id, category(2, food)), HttpStatus.UNPROCESSABLE_CONTENT, "import_not_mapped");
    }

    /**
     * A category archived after the confirmation and before the listener runs: here, in the
     * confirmation's own transaction. The rows before the refused one are not recorded either, and the
     * person starts again from what they had chosen.
     */
    @Test
    void recordsNothingWhenARowIsRefusedAndCanBeConfirmedAgain() {
        UUID id = mapped(checking, STATEMENT);
        transactions.executeWithoutResult(status -> {
            imports.confirm(ana, id, List.of(new RowChoice(3, salary, null), new RowChoice(6, food, null)));
            ledger.archiveAccount(food);
        });

        MvcTestResult failed = awaitStatus(id, "FAILED");
        assertThat(failed)
                .bodyJson()
                .extractingPath("$.failure")
                .isEqualTo(Map.of("line", 6, "code", "category_archived"));
        assertThat(failed)
                .bodyJson()
                .extractingPath("$.choices")
                .isEqualTo(List.of(
                        Map.of("line", 3, "categoryId", salary.toString()),
                        Map.of("line", 6, "categoryId", food.toString())));
        assertThat(failed).bodyJson().extractingPath("$.rows.length()").isEqualTo(6);
        assertThat(entriesOf(ana)).isZero();
        awaitNoPublications();

        assertThat(confirm(id, category(3, salary), transfer(6, savings))).hasStatus(HttpStatus.ACCEPTED);
        MvcTestResult recorded = awaitStatus(id, "RECORDED");
        assertThat(recorded).bodyJson().doesNotHavePath("$.failure");
        assertThat(entriesOf(ana)).isEqualTo(2);
    }

    /** The choices of a failed import were made on the rows of the old mapping. */
    @Test
    void mappingAFailedImportAgainStartsItOver() {
        UUID id = mapped(checking, STATEMENT);
        transactions.executeWithoutResult(status -> {
            imports.confirm(ana, id, List.of(new RowChoice(2, food, null)));
            ledger.archiveAccount(food);
        });
        awaitStatus(id, "FAILED");

        MvcTestResult again = map(ana, id, SIGNED);

        assertThat(again).bodyJson().extractingPath("$.status").isEqualTo("WAITING");
        assertThat(again).bodyJson().doesNotHavePath("$.choices");
        assertThat(again).bodyJson().doesNotHavePath("$.failure");
    }

    @Test
    void aConfirmedImportIsNeitherConfirmedMappedNorDiscardedAgain() {
        UUID id = mapped(checking, STATEMENT);
        String key = UUID.randomUUID().toString();
        assertThat(confirmWithKey(id, key, category(2, food))).hasStatus(HttpStatus.ACCEPTED);
        awaitStatus(id, "RECORDED");

        assertProblem(confirm(id, category(2, food)), HttpStatus.CONFLICT, "import_already_confirmed");
        assertProblem(map(ana, id, SIGNED), HttpStatus.CONFLICT, "import_already_confirmed");
        assertProblem(discard(ana, id), HttpStatus.CONFLICT, "import_already_confirmed");
        MvcTestResult retried = confirmWithKey(id, key, category(2, food));
        assertThat(retried).hasStatus(HttpStatus.ACCEPTED);
        assertThat(retried).bodyJson().extractingPath("$.status").isEqualTo("RECORDING");
        assertThat(entriesOf(ana)).isEqualTo(1);
    }

    /**
     * The app's own export of an account's expenses and income (#146), in both formats, imports into an
     * empty account as the same transactions: exporting that account gives the same rows, in the same
     * order. Its categories are found by the names it writes, so the review's suggestions are confirmed.
     */
    @ParameterizedTest
    @CsvSource({"en, COMMA", "pt-PT, SEMICOLON"})
    void importsTheAppsOwnExportAsTheSameTransactions(String language, String separator) {
        record("EXPENSE", food, 387249, "Mercearia Ribeiro", "2026-11-05");
        record("EXPENSE", food, 120, "Pão, café; \\\"leite\\\"", "2026-11-05");
        record("EXPENSE", food, 500, "=1+1", "2026-11-05");
        record("EXPENSE", food, 500, "=1+1", "2026-11-05");
        record("INCOME", salary, 187499, "Salário de novembro", "2026-11-25");
        record("INCOME", categoryOf(ana, "refunds"), 5, "+351 000 000 000", "2026-11-28");
        String exported = export(checking, language);
        UUID empty = createAccount(ana, "Empty account");

        MvcTestResult uploaded = upload(ana, empty, exported);
        assertThat(uploaded).bodyJson().extractingPath("$.file.separator").isEqualTo(separator);
        UUID id = idOf(uploaded);
        MvcTestResult review = map(ana, id, """
                {"dateColumn": 0, "descriptionColumn": 2, "amountColumn": 5, "moneyOut": "MINUS",
                 "categoryColumn": 3}""");
        assertThat(review)
                .bodyJson()
                .extractingPath("$.rows[*].state")
                .asArray()
                .hasSize(6)
                .containsOnly("NEW");
        List<Integer> lines = JsonPath.read(textOf(review), "$.rows[*].line");
        List<String> categories = JsonPath.read(textOf(review), "$.rows[*].categoryId");
        assertThat(categories).as("every row has a suggestion").hasSameSizeAs(lines);
        String[] suggested = IntStream.range(0, lines.size())
                .mapToObj(row -> category(lines.get(row), UUID.fromString(categories.get(row))))
                .toArray(String[]::new);
        assertThat(confirm(id, suggested)).hasStatus(HttpStatus.ACCEPTED);
        awaitStatus(id, "RECORDED");

        assertThat(export(empty, language).replace("Empty account", "Everyday checking"))
                .isEqualTo(exported);
    }

    /** Nothing of the rows reaches a log line or the outbox, whether they are recorded or refused. */
    @Test
    void logsNothingOfTheRowsItRecords(CapturedOutput output) {
        String secret = "Clinic of Doctor Nobody";
        String file = "Date;Description;Amount\n05-11-2026;" + secret + ";-98765,43\n";
        UUID refused = mapped(checking, file);
        transactions.executeWithoutResult(status -> {
            imports.confirm(ana, refused, List.of(new RowChoice(2, food, null)));
            ledger.archiveAccount(food);
            assertThat(jdbc.sql("SELECT string_agg(serialized_event, '') FROM event_publication")
                            .query(String.class)
                            .single())
                    .contains(refused.toString())
                    .doesNotContain(secret, "9876543");
        });
        awaitStatus(refused, "FAILED");
        confirm(refused, transfer(2, savings));
        awaitStatus(refused, "RECORDED");

        assertThat(output.getAll()).contains("category_archived").doesNotContain(secret, "98765,43", "9876543");
    }

    private UUID mapped(UUID accountId, String file) {
        UUID id = idOf(upload(ana, accountId, file));
        assertThat(map(ana, id, SIGNED)).hasStatusOk();
        return id;
    }

    private static String category(int line, UUID categoryId) {
        return """
                {"line": %d, "categoryId": "%s"}""".formatted(line, categoryId);
    }

    private static String transfer(int line, UUID accountId) {
        return """
                {"line": %d, "transferAccountId": "%s"}""".formatted(line, accountId);
    }

    private MvcTestResult confirm(UUID importId, String... rows) {
        return confirmWithKey(importId, UUID.randomUUID().toString(), rows);
    }

    private MvcTestResult confirmWithKey(UUID importId, String key, String... rows) {
        return mvc.post()
                .uri("/v1/imports/" + importId + "/confirm")
                .with(user(ana.toString()))
                .with(csrf())
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"rows\": [" + String.join(",", rows) + "]}")
                .exchange();
    }

    private MvcTestResult awaitStatus(UUID importId, String status) {
        return await().atMost(Duration.ofSeconds(10))
                .until(() -> get(ana, importId), found -> status.equals(JsonPath.read(textOf(found), "$.status")));
    }

    private void awaitNoPublications() {
        await().atMost(Duration.ofSeconds(10))
                .until(() -> jdbc.sql("SELECT count(*) = 0 FROM event_publication")
                        .query(Boolean.class)
                        .single());
    }

    private void record(String type, UUID categoryId, long minor, String description, String day) {
        assertThat(postJson(
                        ana, "/v1/transactions", """
                        {"type": "%s", "amount": {"amountMinor": %d, "currency": "EUR"}, "occurredOn": "%s",
                         "description": "%s", "categoryId": "%s", "accountId": "%s"}""".formatted(type, minor, day, description, categoryId, checking)))
                .hasStatus(HttpStatus.CREATED);
    }

    private String november() {
        return textOf(mvc.get()
                .uri("/v1/transactions?month=2026-11")
                .with(user(ana.toString()))
                .exchange());
    }

    private String export(UUID accountId, String language) {
        MvcTestResult exported = mvc.get()
                .uri("/v1/transactions/export?from=2026-11-01&to=2026-11-30&accountId=" + accountId + "&language="
                        + language)
                .with(user(ana.toString()))
                // A GET needs no token, but without it the export creates a session (CsrfTokenRepositoryRestorer).
                .with(csrf())
                .exchange();
        assertThat(exported).hasStatusOk();
        return new String(exported.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    private long balanceOf(UUID accountId) {
        return ledger.balance(accountId).minor();
    }
}
