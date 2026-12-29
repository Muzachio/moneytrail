package io.github.muzachio.moneytrail.personal.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.jayway.jsonpath.JsonPath;
import io.github.muzachio.moneytrail.PostgresIntegrationTest;
import io.github.muzachio.moneytrail.identity.UserSignedIn;
import io.github.muzachio.moneytrail.ledger.Account;
import io.github.muzachio.moneytrail.ledger.LedgerOwner;
import io.github.muzachio.moneytrail.ledger.LedgerService;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** GET /v1/transactions/export: a period's transactions as a CSV file, in English and in Portuguese. */
@AutoConfigureMockMvc
class TransactionExportApiTests extends PostgresIntegrationTest {

    private static final String EXPORT = "/v1/transactions/export";
    private static final String NOVEMBER = "from=2026-11-01&to=2026-11-30";
    private static final String BYTE_ORDER_MARK = String.valueOf((char) 0xFEFF);
    private static final String ENGLISH_HEADER = "Date,Type,Description,Category,Account,Amount,Currency";

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private LedgerService ledger;

    @Autowired
    private PersonalLedgers personalLedgers;

    @Autowired
    private CategoryKeys categoryKeys;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcClient jdbc;

    private UUID ana;
    private UUID checking;
    private UUID card;
    private UUID savings;
    private UUID food;
    private UUID salary;

    @BeforeEach
    void signInAnaWithThreeAccounts() {
        ana = signedInUser();
        checking = createAccount("CHECKING", "Everyday checking", 218437);
        card = createAccount("CREDIT_CARD", "Credit card", -31240);
        savings = createAccount("SAVINGS", "Emergency fund", 0);
        food = categoryOf(ana, "food");
        salary = categoryOf(ana, "salary");
    }

    @Test
    void writesThePeriodNewestFirstWithARowForEachAccountATransactionMoves() {
        record(income(salary, checking, 187499, "Salary", "2026-11-25"));
        record(expense(food, card, 3872, "Mercearia Ribeiro", "2026-11-26"));
        record(transfer(checking, savings, 20000, "Monthly savings", "2026-11-26"));
        record(expense(food, card, 999, "The day before", "2026-10-31"));
        record(expense(food, card, 999, "The day after", "2026-12-01"));

        MvcTestResult export = export(ana, NOVEMBER + "&language=en");

        assertThat(export)
                .hasStatusOk()
                .hasContentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .hasHeader(
                        HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"moneytrail-transactions-2026-11-01-2026-11-30.csv\"");
        assertThat(bytesOf(export)).startsWith(0xEF, 0xBB, 0xBF);
        assertThat(textOf(export))
                .isEqualTo(BYTE_ORDER_MARK + ENGLISH_HEADER + "\r\n"
                        + "2026-11-26,Transfer,Monthly savings,,Everyday checking,-200.00,EUR\r\n"
                        + "2026-11-26,Transfer,Monthly savings,,Emergency fund,200.00,EUR\r\n"
                        + "2026-11-26,Expense,Mercearia Ribeiro,Food,Credit card,-38.72,EUR\r\n"
                        + "2026-11-25,Income,Salary,Salary,Everyday checking,1874.99,EUR\r\n");
        assertThat(sumOf(export, ',', '.')).as("income less spending").isEqualTo(187499 - 3872);
    }

    @Test
    void writesSemicolonsDecimalCommasAndThePortugueseNames() {
        UUID pilates = createCategory("Pilates classes");
        record(income(salary, checking, 187499, "Salary", "2026-11-25"));
        record(expense(food, card, 3872, "Mercearia Ribeiro", "2026-11-26"));
        record(expense(pilates, checking, 4500, "November classes", "2026-11-27"));
        record(transfer(checking, savings, 20000, "Monthly savings", "2026-11-28"));

        MvcTestResult export = export(ana, NOVEMBER + "&language=pt-PT");

        assertThat(export).hasStatusOk();
        assertThat(textOf(export))
                .isEqualTo(BYTE_ORDER_MARK + "Data;Tipo;Descrição;Categoria;Conta;Valor;Moeda\r\n"
                        + "2026-11-28;Transferência;Monthly savings;;Everyday checking;-200,00;EUR\r\n"
                        + "2026-11-28;Transferência;Monthly savings;;Emergency fund;200,00;EUR\r\n"
                        + "2026-11-27;Despesa;November classes;Pilates classes;Everyday checking;-45,00;EUR\r\n"
                        + "2026-11-26;Despesa;Mercearia Ribeiro;Alimentação;Credit card;-38,72;EUR\r\n"
                        + "2026-11-25;Receita;Salary;Salário;Everyday checking;1874,99;EUR\r\n");
    }

    @Test
    void writesEnglishWhenNoLanguageIsGiven() {
        record(expense(food, card, 3872, "Mercearia Ribeiro", "2026-11-26"));

        assertThat(linesOf(export(ana, NOVEMBER)))
                .containsExactly(
                        BYTE_ORDER_MARK + ENGLISH_HEADER,
                        "2026-11-26,Expense,Mercearia Ribeiro,Food,Credit card,-38.72,EUR");
    }

    @Test
    void writesOnlyTheCurrentVersionOfAnEditedTransactionAndNothingOfAReversedOne() {
        UUID dinner = record(expense(food, card, 2570, "Dinner out", "2026-11-22"));
        edit(dinner, expense(food, card, 2750, "Dinner out with Ana", "2026-11-23"));
        UUID cinema = record(expense(food, card, 1500, "Cinema", "2026-11-24"));
        reverse(cinema);

        assertThat(linesOf(export(ana, NOVEMBER)))
                .as("no opening balance, no reversal, no old or reversed version")
                .containsExactly(
                        BYTE_ORDER_MARK + ENGLISH_HEADER,
                        "2026-11-23,Expense,Dinner out with Ana,Food,Credit card,-27.50,EUR");
    }

    /** Like a bank statement: the rows of one account add up to how much its balance changed. */
    @Test
    void writesOnlyTheRowsOfOneAccountWhichAddUpToItsChange() {
        record(income(salary, checking, 187499, "Salary", "2026-11-25"));
        record(expense(food, card, 3872, "Mercearia Ribeiro", "2026-11-26"));
        record(transfer(checking, savings, 20000, "Monthly savings", "2026-11-26"));
        record(transfer(checking, card, 31240, "Card payment", "2026-11-27"));

        MvcTestResult export = export(ana, NOVEMBER + "&accountId=" + checking);

        assertThat(linesOf(export))
                .containsExactly(
                        BYTE_ORDER_MARK + ENGLISH_HEADER,
                        "2026-11-27,Transfer,Card payment,,Everyday checking,-312.40,EUR",
                        "2026-11-26,Transfer,Monthly savings,,Everyday checking,-200.00,EUR",
                        "2026-11-25,Income,Salary,Salary,Everyday checking,1874.99,EUR");
        assertThat(sumOf(export, ',', '.')).isEqualTo(ledger.balance(checking).minor() - 218437);
        assertThat(linesOf(export(ana, NOVEMBER + "&accountId=" + card)))
                .containsExactly(
                        BYTE_ORDER_MARK + ENGLISH_HEADER,
                        "2026-11-27,Transfer,Card payment,,Credit card,312.40,EUR",
                        "2026-11-26,Expense,Mercearia Ribeiro,Food,Credit card,-38.72,EUR");
    }

    /**
     * The API strips blanks around a description, so the tab and the return a formula could hide behind
     * are left to TransactionCsvTests; the account and the category the person typed are escaped too.
     */
    @Test
    void escapesTextThatASpreadsheetWouldRunAsAFormula() {
        UUID cash = createAccount("CASH", "@Wallet", 0);
        UUID misc = createCategory("-Misc");
        record(expense(food, cash, 100, "=HYPERLINK(\\\"https://example.com\\\")", "2026-11-20"));
        record(expense(misc, cash, 200, "+351 912 345 678", "2026-11-21"));
        record(expense(food, cash, 300, "-5 off; lunch, with Ana", "2026-11-22"));

        assertThat(linesOf(export(ana, NOVEMBER + "&accountId=" + cash + "&language=en")))
                .containsExactly(
                        BYTE_ORDER_MARK + ENGLISH_HEADER,
                        "2026-11-22,Expense,\"'-5 off; lunch, with Ana\",Food,'@Wallet,-3.00,EUR",
                        "2026-11-21,Expense,'+351 912 345 678,'-Misc,'@Wallet,-2.00,EUR",
                        "2026-11-20,Expense,\"'=HYPERLINK(\"\"https://example.com\"\")\",Food,'@Wallet,-1.00,EUR");
        assertThat(linesOf(export(ana, NOVEMBER + "&accountId=" + cash + "&language=pt-PT")))
                .contains("2026-11-22;Despesa;\"'-5 off; lunch, with Ana\";Alimentação;'@Wallet;-3,00;EUR");
    }

    @Test
    void anEmptyPeriodHasOnlyTheColumnNames() {
        assertThat(textOf(export(ana, NOVEMBER))).isEqualTo(BYTE_ORDER_MARK + ENGLISH_HEADER + "\r\n");
    }

    /**
     * Several pages, and an edit committed after the first one is written: without one snapshot, the
     * oldest transaction would be neither on the pages still to come (its version is reversed) nor on
     * the first (its correction sorts before where that page ended), and would be missing.
     */
    @Test
    void writesEveryPageFromOneSnapshotEvenIfATransactionIsEditedMeanwhile() throws IOException {
        UUID oldest = record(expense(food, card, 100, "Oldest", "2026-11-01"));
        for (int day = 2; day <= 5; day++) {
            record(expense(food, card, 100L * day, "Day " + day, "2026-11-0" + day));
        }
        TransactionExports exports =
                new TransactionExports(ledger, personalLedgers, categoryKeys, transactionManager, 2);
        TransactionExports.Export export =
                exports.prepare(ana, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), null, CsvLanguage.ENGLISH);
        AtomicBoolean edited = new AtomicBoolean();
        ByteArrayOutputStream out = new ByteArrayOutputStream() {
            @Override
            public void flush() {
                if (edited.compareAndSet(false, true)) {
                    // In another thread: this one is in the export's read-only transaction.
                    CompletableFuture.runAsync(() -> edit(oldest, expense(food, card, 100, "Moved", "2026-11-30")))
                            .join();
                }
            }
        };

        exports.write(export, out);

        assertThat(edited).isTrue();
        assertThat(out.toString(StandardCharsets.UTF_8).split("\r\n"))
                .containsExactly(
                        BYTE_ORDER_MARK + ENGLISH_HEADER,
                        "2026-11-05,Expense,Day 5,Food,Credit card,-5.00,EUR",
                        "2026-11-04,Expense,Day 4,Food,Credit card,-4.00,EUR",
                        "2026-11-03,Expense,Day 3,Food,Credit card,-3.00,EUR",
                        "2026-11-02,Expense,Day 2,Food,Credit card,-2.00,EUR",
                        "2026-11-01,Expense,Oldest,Food,Credit card,-1.00,EUR");
        assertThat(linesOf(export(ana, NOVEMBER)))
                .as("the next export sees the edit")
                .contains("2026-11-30,Expense,Moved,Food,Credit card,-1.00,EUR")
                .doesNotContain("2026-11-01,Expense,Oldest,Food,Credit card,-1.00,EUR");
    }

    @Test
    void refusesAPeriodThatEndsBeforeItStarts() {
        assertThat(export(ana, "from=2026-11-30&to=2026-11-01"))
                .hasStatus(HttpStatus.BAD_REQUEST)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson()
                .extractingPath("$.code")
                .isEqualTo("invalid_period");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "to=2026-11-30",
                "from=2026-11-01",
                "from=2026-11-31&to=2026-12-31",
                "from=November&to=2026-11-30",
                "from=2026-11-01&to=2026-11-30&language=fr",
                "from=2026-11-01&to=2026-11-30&language=pt",
                "from=2026-11-01&to=2026-11-30&accountId=checking"
            })
    void refusesAnInvalidQuery(String query) {
        assertThat(export(ana, query))
                .hasStatus(HttpStatus.BAD_REQUEST)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson()
                .extractingPath("$.code")
                .isEqualTo("bad_request");
    }

    @Test
    void anotherUsersTransactionsAreNotWrittenAndTheirAccountIsNotFound() {
        record(expense(food, card, 1840, "Brunch", "2026-11-21"));
        UUID rui = signedInUser();

        assertThat(textOf(export(rui, NOVEMBER))).isEqualTo(BYTE_ORDER_MARK + ENGLISH_HEADER + "\r\n");
        assertNotFound(export(rui, NOVEMBER + "&accountId=" + card));
        assertNotFound(export(ana, NOVEMBER + "&accountId=" + food));
        assertNotFound(export(ana, NOVEMBER + "&accountId=" + UUID.randomUUID()));
    }

    @Test
    void withoutASessionTheExportAnswers401() {
        assertThat(mvc.get().uri(EXPORT + "?" + NOVEMBER)).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    private static void assertNotFound(MvcTestResult result) {
        assertThat(result)
                .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson()
                .extractingPath("$.code")
                .isEqualTo("account_not_found");
    }

    /** A user who has signed in: the sign-in transaction published UserSignedIn. */
    private UUID signedInUser() {
        UUID userId = jdbc.sql("INSERT INTO users (email, name) VALUES (:email, 'Export Test') RETURNING id")
                .param("email", "export-" + UUID.randomUUID() + "@example.com")
                .query(UUID.class)
                .single();
        transactions.executeWithoutResult(status -> events.publishEvent(new UserSignedIn(userId)));
        return userId;
    }

    private MvcTestResult export(UUID userId, String query) {
        return mvc.get()
                .uri(EXPORT + "?" + query)
                .with(user(userId.toString()))
                // A GET needs no token, but without it the export creates a session (CsrfTokenRepositoryRestorer).
                .with(csrf())
                .exchange();
    }

    private UUID createAccount(String type, String name, long openingBalance) {
        return idOf(created(mvc.post()
                .uri("/v1/accounts")
                .with(user(ana.toString()))
                .with(csrf())
                .header("Idempotency-Key", newKey())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"name": "%s", "type": "%s", "currency": "EUR",
                         "openingBalance": {"amountMinor": %d, "currency": "EUR"}}""".formatted(name, type, openingBalance))
                .exchange()));
    }

    private UUID createCategory(String name) {
        return idOf(created(mvc.post()
                .uri("/v1/categories")
                .with(user(ana.toString()))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"kind\": \"EXPENSE\", \"name\": \"%s\"}".formatted(name))
                .exchange()));
    }

    private UUID record(String body) {
        return idOf(created(mvc.post()
                .uri("/v1/transactions")
                .with(user(ana.toString()))
                .with(csrf())
                .header("Idempotency-Key", newKey())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange()));
    }

    private void edit(UUID transactionId, String replacement) {
        reverse(transactionId, "{\"replacement\": " + replacement + "}");
    }

    private void reverse(UUID transactionId) {
        reverse(transactionId, null);
    }

    private void reverse(UUID transactionId, @Nullable String body) {
        var request = mvc.post()
                .uri("/v1/transactions/" + transactionId + "/reverse")
                .with(user(ana.toString()))
                .with(csrf())
                .header("Idempotency-Key", newKey());
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        assertThat(request.exchange()).hasStatusOk();
    }

    private static String expense(UUID categoryId, UUID accountId, long amountMinor, String description, String day) {
        return movement("EXPENSE", amountMinor, description, day)
                + ", \"categoryId\": \"%s\", \"accountId\": \"%s\"}".formatted(categoryId, accountId);
    }

    private static String income(UUID categoryId, UUID accountId, long amountMinor, String description, String day) {
        return movement("INCOME", amountMinor, description, day)
                + ", \"categoryId\": \"%s\", \"accountId\": \"%s\"}".formatted(categoryId, accountId);
    }

    private static String transfer(
            UUID fromAccountId, UUID toAccountId, long amountMinor, String description, String day) {
        return movement("TRANSFER", amountMinor, description, day)
                + ", \"fromAccountId\": \"%s\", \"toAccountId\": \"%s\"}".formatted(fromAccountId, toAccountId);
    }

    private static String movement(String type, long amountMinor, String description, String day) {
        return """
                {"type": "%s", "amount": {"amountMinor": %d, "currency": "EUR"}, "occurredOn": "%s",
                 "description": "%s\"""".formatted(type, amountMinor, day, description);
    }

    private UUID categoryOf(UUID userId, String key) {
        UUID ledgerId =
                ledger.findLedger(LedgerOwner.user(userId)).orElseThrow().id();
        return ledger.accounts(ledgerId).stream()
                .filter(account -> key.equals(account.subtype()))
                .map(Account::id)
                .findFirst()
                .orElseThrow();
    }

    private static MvcTestResult created(MvcTestResult result) {
        assertThat(result).hasStatus(HttpStatus.CREATED);
        return result;
    }

    private static UUID idOf(MvcTestResult result) {
        return UUID.fromString(JsonPath.read(textOf(result), "$.id"));
    }

    private static byte[] bytesOf(MvcTestResult result) {
        return result.getResponse().getContentAsByteArray();
    }

    private static String textOf(MvcTestResult result) {
        return new String(bytesOf(result), StandardCharsets.UTF_8);
    }

    /** The file's lines, each without its CRLF. */
    private static List<String> linesOf(MvcTestResult result) {
        assertThat(result).hasStatusOk();
        String text = textOf(result);
        assertThat(text).endsWith("\r\n");
        return Arrays.asList(text.substring(0, text.length() - 2).split("\r\n", -1));
    }

    /** The amounts of every row, in minor units, read as an import would read them. */
    private static long sumOf(MvcTestResult result, char separator, char decimalMark) {
        return linesOf(result).stream()
                .skip(1)
                .map(line -> line.split(String.valueOf(separator), -1)[5])
                .mapToLong(amount -> Long.parseLong(amount.replace(String.valueOf(decimalMark), "")))
                .sum();
    }

    private static String newKey() {
        return UUID.randomUUID().toString();
    }
}
