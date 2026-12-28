package io.github.muzachio.moneytrail.imports.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.jayway.jsonpath.JsonPath;
import io.github.muzachio.moneytrail.PostgresIntegrationTest;
import io.github.muzachio.moneytrail.identity.UserSignedIn;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * POST /v1/imports, GET and DELETE /v1/imports/{id} and PUT /v1/imports/{id}/mapping (ADR-0021): a
 * statement is read, mapped and reviewed, and nothing is recorded. Every statement is invented.
 */
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ImportsApiTests extends PostgresIntegrationTest {

    private static final Charset WINDOWS_1252 = Charset.forName("windows-1252");
    private static final String BYTE_ORDER_MARK = String.valueOf((char) 0xFEFF);

    private static final String SIGNED = """
            {"dateColumn": 0, "descriptionColumn": 1, "amountColumn": 2, "moneyOut": "MINUS"}""";

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcClient jdbc;

    private UUID ana;
    private UUID checking;
    private UUID savings;
    private UUID food;
    private UUID salary;

    @BeforeEach
    void signInAnaWithTwoAccounts() {
        ana = signedInUser();
        checking = createAccount(ana, "Everyday checking");
        savings = createAccount(ana, "Emergency fund");
        food = categoryOf(ana, "food");
        salary = categoryOf(ana, "salary");
    }

    @Test
    void answersTheColumnsAndTheFirstRowsOfANewKindOfFile() {
        MvcTestResult uploaded = upload(ana, checking, """
                Data Mov.;Data Valor;Descrição;Débito;Crédito;Saldo
                01-11-2026;01-11-2026;RENDA;650,00;;1.534,37
                02-11-2026;02-11-2026;PADARIA;1,20;;1.533,17
                03-11-2026;03-11-2026;PADARIA;1,20;;1.531,97
                04-11-2026;04-11-2026;PADARIA;1,20;;1.530,77
                05-11-2026;05-11-2026;PADARIA;1,20;;1.529,57
                06-11-2026;06-11-2026;PADARIA;1,20;;1.528,37
                """.getBytes(WINDOWS_1252));

        var body = assertThat(uploaded)
                .hasStatus(HttpStatus.CREATED)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .bodyJson();
        body.extractingPath("$.accountId").isEqualTo(checking.toString());
        body.extractingPath("$.encoding").isEqualTo("WINDOWS_1252");
        body.extractingPath("$.separator").isEqualTo("SEMICOLON");
        body.extractingPath("$.columns")
                .isEqualTo(List.of("Data Mov.", "Data Valor", "Descrição", "Débito", "Crédito", "Saldo"));
        body.extractingPath("$.rowCount").isEqualTo(6);
        body.extractingPath("$.firstRows.length()").isEqualTo(5);
        body.extractingPath("$.firstRows[0]")
                .isEqualTo(List.of("01-11-2026", "01-11-2026", "RENDA", "650,00", "", "1.534,37"));
        body.doesNotHavePath("$.mapping");
        body.doesNotHavePath("$.rows");

        assertThat(get(ana, idOf(uploaded))).hasStatusOk().bodyJson().isEqualTo(textOf(uploaded));
        assertThat(entriesOf(ana)).as("nothing is recorded").isZero();
    }

    @Test
    void readsTheRowsByADebitAndACreditColumnGuessingTheFormats() {
        UUID id = idOf(upload(ana, checking, """
                Data;Descrição;Débito;Crédito;Categoria
                05-11-2026;Padaria;1,20;;Alimentação
                25-11-2026;Vencimento;;1.874,99;salário
                Saldo final;;;1.873,79;
                """));

        var body = assertThat(map(ana, id, """
                {"dateColumn": 0, "descriptionColumn": 1, "debitColumn": 2, "creditColumn": 3, "categoryColumn": 4}""")).hasStatusOk().bodyJson();
        body.extractingPath("$.mapping")
                .isEqualTo(Map.of(
                        "dateColumn", 0,
                        "descriptionColumn", 1,
                        "debitColumn", 2,
                        "creditColumn", 3,
                        "categoryColumn", 4,
                        "dateFormat", "DAY_MONTH_YEAR",
                        "decimalSeparator", "COMMA"));
        body.extractingPath("$.rows[0]")
                .isEqualTo(Map.of(
                        "line", 2,
                        "state", "NEW",
                        "occurredOn", "2026-11-05",
                        "description", "Padaria",
                        "type", "EXPENSE",
                        "amount", Map.of("amountMinor", 120, "currency", "EUR"),
                        "categoryId", food.toString()));
        body.extractingPath("$.rows[1].type").isEqualTo("INCOME");
        body.extractingPath("$.rows[1].amount.amountMinor").isEqualTo(187499);
        body.extractingPath("$.rows[1].categoryId").isEqualTo(salary.toString());
        body.extractingPath("$.rows[2]").isEqualTo(Map.of("line", 4, "state", "UNREADABLE", "problem", "DATE"));
    }

    /** Commas, points and the month first, in UTF-8 with a byte order mark: an American export. */
    @Test
    void readsAnotherFormatAndLetsThePersonChangeTheGuesses() {
        UUID id = idOf(upload(
                ana,
                checking,
                BYTE_ORDER_MARK + "Date,Description,Amount\n11/05/2026,\"Bakery, corner\",\"1,234.50\"\n"));

        var guessed = assertThat(map(ana, id, """
                {"dateColumn": 0, "descriptionColumn": 1, "amountColumn": 2, "moneyOut": "PLUS"}""")).hasStatusOk().bodyJson();
        guessed.extractingPath("$.mapping.dateFormat").isEqualTo("DAY_MONTH_YEAR");
        guessed.extractingPath("$.mapping.decimalSeparator").isEqualTo("POINT");
        guessed.extractingPath("$.rows[0].occurredOn").isEqualTo("2026-05-11");

        var changed = assertThat(map(ana, id, """
                {"dateColumn": 0, "descriptionColumn": 1, "amountColumn": 2, "moneyOut": "PLUS",
                 "dateFormat": "MONTH_DAY_YEAR", "decimalSeparator": "POINT"}""")).hasStatusOk().bodyJson();
        changed.extractingPath("$.rows[0].occurredOn").isEqualTo("2026-11-05");
        changed.extractingPath("$.rows[0].description").isEqualTo("Bakery, corner");
        changed.extractingPath("$.rows[0].type").isEqualTo("EXPENSE");
        changed.extractingPath("$.rows[0].amount.amountMinor").isEqualTo(123450);
    }

    @Test
    void readsAFileSplitByTabs() {
        var body = assertThat(upload(ana, checking, "Date\tDescription\tAmount\n2026-11-05\tBakery\t-1.20\n"))
                .hasStatus(HttpStatus.CREATED)
                .bodyJson();

        body.extractingPath("$.separator").isEqualTo("TAB");
        body.extractingPath("$.columns").isEqualTo(List.of("Date", "Description", "Amount"));
    }

    @Test
    void appliesTheMappingThisAccountLastUsedForTheSameColumns() {
        map(ana, idOf(upload(ana, checking, "Date;Description;Amount\n05-11-2026;Bakery;-1,20\n")), """
                {"dateColumn": 0, "descriptionColumn": 1, "amountColumn": 2, "moneyOut": "PLUS"}""");
        map(ana, idOf(upload(ana, checking, "Date;Description;Amount\n05-11-2026;Bakery;-1,20\n")), SIGNED);

        String december = "date;DESCRIPTION;Amount\n05-12-2026;Bakery;-1,20\n";
        var next = assertThat(upload(ana, checking, december))
                .hasStatus(HttpStatus.CREATED)
                .bodyJson();
        next.extractingPath("$.mapping.amountColumn").isEqualTo(2);
        next.extractingPath("$.mapping.moneyOut").isEqualTo("MINUS");
        next.extractingPath("$.rows[0].type").isEqualTo("EXPENSE");

        assertThat(upload(ana, savings, december))
                .as("another account")
                .bodyJson()
                .doesNotHavePath("$.mapping");
        assertThat(upload(ana, checking, "Date;Amount;Description\n05-12-2026;-1,20;Bakery\n"))
                .as("other columns")
                .bodyJson()
                .doesNotHavePath("$.mapping");
    }

    /** At most 3 days apart, in the same direction, transfers included; edits and reversals count. */
    @Test
    void pointsAtTheTransactionARowLooksLike() {
        UUID bakery = record(expense(checking, 120, "Bakery by hand", "2026-11-03"));
        UUID saved = record("""
                {"type": "TRANSFER", "amount": {"amountMinor": 20000, "currency": "EUR"}, "occurredOn": "2026-11-20",
                 "description": "Monthly savings", "fromAccountId": "%s", "toAccountId": "%s"}""".formatted(checking, savings));
        UUID reversed = record(expense(checking, 777, "Cinema", "2026-11-10"));
        assertThat(postJson(ana, "/v1/transactions/" + reversed + "/reverse", "{}"))
                .hasStatusOk();
        record(expense(savings, 555, "Another account", "2026-11-10"));

        var body = assertThat(review(checking, """
                Date;Description;Amount
                06-11-2026;PADARIA;-1,20
                07-11-2026;PADARIA;-1,20
                05-11-2026;PADARIA;1,20
                21-11-2026;TRF POUPANCA;-200,00
                10-11-2026;CINEMA;-7,77
                10-11-2026;OTHER;-5,55
                """)).bodyJson();

        body.extractingPath("$.rows[*].state")
                .isEqualTo(List.of("LOOKS_RECORDED", "NEW", "NEW", "LOOKS_RECORDED", "NEW", "NEW"));
        body.extractingPath("$.rows[0].looksLike")
                .isEqualTo(Map.of(
                        "transactionId", bakery.toString(),
                        "occurredOn", "2026-11-03",
                        "description", "Bakery by hand"));
        body.extractingPath("$.rows[3].looksLike.transactionId").isEqualTo(saved.toString());
    }

    @Test
    void doesNotTakeTheOpeningBalanceForATransaction() {
        var body = assertThat(review(
                        checking,
                        "Date;Description;Amount\n%s;Transfer in;1.000,00\n"
                                .formatted(LocalDate.now(ZoneId.of("Europe/Lisbon")))))
                .bodyJson();

        body.extractingPath("$.rows[0].state").isEqualTo("NEW");
    }

    /**
     * A row that an earlier import recorded is skipped, once for each time it was recorded, and its
     * transaction makes no other row of the file look recorded.
     */
    @Test
    void skipsTheRowsThisAccountImportedBefore() {
        String file =
                "Date;Description;Amount\n05-11-2026;Coffee;-1,20\n05-11-2026;Coffee;-1,20\n06-11-2026;Coffee;-1,20\n";
        UUID coffee = record(expense(checking, 120, "Coffee", "2026-11-05"));
        importedBefore(checking, coffee, new StatementRow.Read(2, LocalDate.of(2026, 11, 5), "COFFEE", -120, ""));

        assertThat(review(checking, file))
                .bodyJson()
                .extractingPath("$.rows[*].state")
                .isEqualTo(List.of("IMPORTED_BEFORE", "NEW", "NEW"));
        assertThat(review(savings, file))
                .as("another account")
                .bodyJson()
                .extractingPath("$.rows[*].state")
                .isEqualTo(List.of("NEW", "NEW", "NEW"));
    }

    /** The file's own category wins; one chosen before counts only while a new transaction may use it. */
    @Test
    void suggestsTheCategoryTheFileNamesOrTheOneChosenBefore() {
        UUID pilates = idOf(postJson(ana, "/v1/categories", """
                {"kind": "EXPENSE", "name": "Pilates"}"""));
        UUID closed = idOf(postJson(ana, "/v1/categories", """
                {"kind": "EXPENSE", "name": "Old hobby"}"""));
        chosenBefore(ana, "Corner shop", food);
        chosenBefore(ana, "Studio", closed);
        archiveCategory(closed);
        UUID id = idOf(upload(ana, checking, """
                Date;Description;Amount;Category
                05-11-2026;CORNER  SHOP;-1,00;
                05-11-2026;Corner shop;-2,00;PILATES
                05-11-2026;Corner shop;3,00;
                05-11-2026;Studio;-4,00;Old hobby
                05-11-2026;Somewhere;-5,00;Unknown
                05-11-2026;Somewhere;-6,00;Food
                """));

        var body = assertThat(map(ana, id, """
                {"dateColumn": 0, "descriptionColumn": 1, "amountColumn": 2, "moneyOut": "MINUS", "categoryColumn": 3}""")).hasStatusOk().bodyJson();

        body.extractingPath("$.rows[0].categoryId").isEqualTo(food.toString());
        body.extractingPath("$.rows[1].categoryId").isEqualTo(pilates.toString());
        body.doesNotHavePath("$.rows[2].categoryId");
        body.doesNotHavePath("$.rows[3].categoryId");
        body.doesNotHavePath("$.rows[4].categoryId");
        body.extractingPath("$.rows[5].categoryId").isEqualTo(food.toString());
    }

    @Test
    void refusesAFileItCannotReadAndKeepsNothing() {
        assertProblem(upload(ana, checking, "just text\n"), HttpStatus.UNPROCESSABLE_CONTENT, "import_file_unreadable");
        assertProblem(
                upload(ana, checking, "05-11-2026;Bakery;-1,20\n"),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "import_header_missing");
        assertProblem(
                upload(ana, checking, "Date;Description;Amount\n"),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "import_file_empty");
        assertProblem(
                upload(ana, checking, "Date;Amount\n" + "05-11-2026;1\n".repeat(5_001)),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "import_too_many_rows");
        assertProblem(upload(ana, checking, new byte[0]), HttpStatus.BAD_REQUEST, "bad_request");
        assertThat(importsOf(ana)).isZero();
    }

    @Test
    void takesAFileOfOneMegabyteAndNoByteMore() {
        String header = "Date;Description;Amount\n05-11-2026;Bakery;-1,20\n06-11-2026;";
        String most = header + "x".repeat(1024 * 1024 - header.length() - 6) + ";-1,20";

        assertThat(upload(ana, checking, most)).hasStatus(HttpStatus.CREATED);
        assertProblem(upload(ana, checking, most + "0"), HttpStatus.CONTENT_TOO_LARGE, "import_file_too_large");
        assertThat(importsOf(ana)).isEqualTo(1);
    }

    @Test
    void refusesAnAccountNoTransactionCanUse() {
        String file = "Date;Description;Amount\n05-11-2026;Bakery;-1,20\n";
        assertProblem(upload(ana, food, file), HttpStatus.UNPROCESSABLE_CONTENT, "account_not_found");
        assertThat(patchJson(ana, "/v1/accounts/" + savings, """
                {"archived": true}""")).hasStatusOk();
        assertProblem(upload(ana, savings, file), HttpStatus.UNPROCESSABLE_CONTENT, "account_archived");
        UUID group = idOf(postJson(ana, "/v1/groups", """
                {"name": "Flat"}"""));
        assertThat(putJson(ana, "/v1/groups/" + group + "/mirror", """
                {"categoryId": "%s", "accountId": "%s"}""".formatted(food, checking)))
                .hasStatusOk();
        UUID groupAccount = jdbc.sql("SELECT account_id FROM group_mirrors WHERE group_id = :group")
                .param("group", group)
                .query(UUID.class)
                .single();
        assertProblem(upload(ana, groupAccount, file), HttpStatus.UNPROCESSABLE_CONTENT, "account_from_group");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"dateColumn\": 0, \"descriptionColumn\": 1}",
                "{\"dateColumn\": 0, \"descriptionColumn\": 1, \"amountColumn\": 2}",
                "{\"dateColumn\": 0, \"descriptionColumn\": 1, \"debitColumn\": 2}",
                "{\"dateColumn\": 0, \"descriptionColumn\": 1, \"amountColumn\": 2, \"moneyOut\": \"MINUS\", \"creditColumn\": 3}",
                "{\"dateColumn\": 0, \"descriptionColumn\": 0, \"amountColumn\": 2, \"moneyOut\": \"MINUS\"}",
                "{\"dateColumn\": -1, \"descriptionColumn\": 1, \"amountColumn\": 2, \"moneyOut\": \"MINUS\"}"
            })
    void refusesAMappingThatDoesNotSayWhereEachThingIs(String mapping) {
        UUID id = idOf(upload(ana, checking, "Date;Description;Amount\n05-11-2026;Bakery;-1,20\n"));

        assertProblem(map(ana, id, mapping), HttpStatus.BAD_REQUEST, "bad_request");
        assertThat(get(ana, id)).bodyJson().doesNotHavePath("$.mapping");
    }

    @Test
    void refusesAColumnTheFileDoesNotHave() {
        UUID id = idOf(upload(ana, checking, "Date;Description;Amount\n05-11-2026;Bakery;-1,20\n"));

        assertProblem(map(ana, id, """
                {"dateColumn": 0, "descriptionColumn": 1, "amountColumn": 3, "moneyOut": "MINUS"}"""), HttpStatus.UNPROCESSABLE_CONTENT, "import_column_not_found");
    }

    @Test
    void discardingDeletesTheFile() {
        UUID id = idOf(upload(ana, checking, "Date;Description;Amount\n05-11-2026;Bakery;-1,20\n"));

        assertThat(discard(ana, id)).hasStatus(HttpStatus.NO_CONTENT);

        assertThat(importsOf(ana)).isZero();
        assertProblem(get(ana, id), HttpStatus.NOT_FOUND, "import_not_found");
        assertProblem(discard(ana, id), HttpStatus.NOT_FOUND, "import_not_found");
        assertProblem(map(ana, id, SIGNED), HttpStatus.NOT_FOUND, "import_not_found");
    }

    /** Nothing a statement holds reaches a log line, whether it is read or refused. */
    @Test
    void logsNothingOfWhatAFileHolds(CapturedOutput output) {
        String secret = "Clinic of Doctor Nobody";
        UUID id = idOf(upload(ana, checking, "Date;Description;Amount\n05-11-2026;" + secret + ";-98765,43\n"));
        assertThat(map(ana, id, SIGNED)).hasStatusOk();
        assertThat(get(ana, id)).hasStatusOk();
        upload(ana, checking, "05-11-2026;" + secret + ";-98765,43\n");
        discard(ana, id);

        assertThat(output.getAll()).doesNotContain(secret, "98765,43");
    }

    /** Uploads the file and maps it as date, description and a signed amount. */
    private MvcTestResult review(UUID accountId, String file) {
        MvcTestResult reviewed = map(ana, idOf(upload(ana, accountId, file)), SIGNED);
        assertThat(reviewed).hasStatusOk();
        return reviewed;
    }

    /** What confirming an import will write: the row's hash with the entry it became. */
    private void importedBefore(UUID accountId, UUID entryId, StatementRow.Read row) {
        UUID importId = idOf(upload(ana, accountId, "Date;Description;Amount\n01-10-2026;Earlier;-9,99\n"));
        jdbc.sql("""
                        INSERT INTO imported_rows (account_id, row_hash, import_id, entry_id)
                        VALUES (:account, decode(:hash, 'hex'), :import, :entry)""")
                .param("account", accountId)
                .param("hash", Hashes.ofRows(List.of(row)).getFirst())
                .param("import", importId)
                .param("entry", entryId)
                .update();
    }

    private void chosenBefore(UUID userId, String description, UUID categoryId) {
        jdbc.sql("""
                        INSERT INTO import_categories (user_id, description_hash, category_id)
                        VALUES (:user, decode(:hash, 'hex'), :category)""")
                .param("user", userId)
                .param("hash", Hashes.ofDescription(description))
                .param("category", categoryId)
                .update();
    }

    private void archiveCategory(UUID categoryId) {
        assertThat(patchJson(ana, "/v1/categories/" + categoryId, """
                {"archived": true}""")).hasStatusOk();
    }

    private UUID record(String transaction) {
        return idOf(postJson(ana, "/v1/transactions", transaction));
    }

    private String expense(UUID accountId, long minor, String description, String day) {
        return """
                {"type": "EXPENSE", "amount": {"amountMinor": %d, "currency": "EUR"}, "occurredOn": "%s",
                 "description": "%s", "categoryId": "%s", "accountId": "%s"}""".formatted(minor, day, description, food, accountId);
    }

    private long importsOf(UUID userId) {
        return jdbc.sql("SELECT count(*) FROM imports WHERE user_id = :user")
                .param("user", userId)
                .query(Long.class)
                .single();
    }

    /** Beside the two opening balances. */
    private long entriesOf(UUID userId) {
        return jdbc.sql("SELECT count(*) - 2 FROM journal_entries WHERE created_by = :user")
                .param("user", userId)
                .query(Long.class)
                .single();
    }

    private MvcTestResult upload(UUID userId, UUID accountId, String file) {
        return upload(userId, accountId, file.getBytes(StandardCharsets.UTF_8));
    }

    private MvcTestResult upload(UUID userId, UUID accountId, byte[] file) {
        return mvc.post()
                .uri("/v1/imports?accountId=" + accountId)
                .with(user(userId.toString()))
                .with(csrf())
                .contentType("text/csv")
                .content(file)
                .exchange();
    }

    private MvcTestResult map(UUID userId, UUID importId, String mapping) {
        return putJson(userId, "/v1/imports/" + importId + "/mapping", mapping);
    }

    private MvcTestResult get(UUID userId, UUID importId) {
        return mvc.get()
                .uri("/v1/imports/" + importId)
                .with(user(userId.toString()))
                .exchange();
    }

    private MvcTestResult discard(UUID userId, UUID importId) {
        return mvc.delete()
                .uri("/v1/imports/" + importId)
                .with(user(userId.toString()))
                .with(csrf())
                .exchange();
    }

    private MvcTestResult postJson(UUID userId, String uri, String body) {
        return mvc.post()
                .uri(uri)
                .with(user(userId.toString()))
                .with(csrf())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private MvcTestResult putJson(UUID userId, String uri, String body) {
        return mvc.put()
                .uri(uri)
                .with(user(userId.toString()))
                .with(csrf())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private MvcTestResult patchJson(UUID userId, String uri, String body) {
        return mvc.patch()
                .uri(uri)
                .with(user(userId.toString()))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private UUID createAccount(UUID userId, String name) {
        return idOf(postJson(userId, "/v1/accounts", """
                {"name": "%s", "type": "CHECKING", "currency": "EUR",
                 "openingBalance": {"amountMinor": 100000, "currency": "EUR"}}""".formatted(name)));
    }

    private UUID categoryOf(UUID userId, String key) {
        String categories = textOf(
                mvc.get().uri("/v1/categories").with(user(userId.toString())).exchange());
        List<String> found = JsonPath.read(categories, "$.items[?(@.key == '" + key + "')].id");
        return UUID.fromString(found.getFirst());
    }

    private UUID signedInUser() {
        UUID userId = jdbc.sql("INSERT INTO users (email, name) VALUES (:email, 'Imports Test') RETURNING id")
                .param("email", "imports-" + UUID.randomUUID() + "@example.com")
                .query(UUID.class)
                .single();
        transactions.executeWithoutResult(status -> events.publishEvent(new UserSignedIn(userId)));
        return userId;
    }

    private static UUID idOf(MvcTestResult result) {
        assertThat(result).hasStatus(HttpStatus.CREATED);
        return UUID.fromString(JsonPath.read(textOf(result), "$.id"));
    }

    private static String textOf(MvcTestResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    private static void assertProblem(MvcTestResult result, HttpStatus status, String code) {
        assertThat(result)
                .hasStatus(status)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson()
                .extractingPath("$.code")
                .isEqualTo(code);
    }
}
