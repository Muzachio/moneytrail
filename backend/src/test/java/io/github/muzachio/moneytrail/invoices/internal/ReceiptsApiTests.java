package io.github.muzachio.moneytrail.invoices.internal;

import static io.github.muzachio.moneytrail.invoices.internal.ReceiptCodes.MERCHANT;
import static io.github.muzachio.moneytrail.invoices.internal.ReceiptCodes.OTHER_MERCHANT;
import static io.github.muzachio.moneytrail.invoices.internal.ReceiptCodes.code;
import static io.github.muzachio.moneytrail.invoices.internal.ReceiptCodes.creditNote;
import static io.github.muzachio.moneytrail.invoices.internal.ReceiptCodes.invoice;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.jayway.jsonpath.JsonPath;
import io.github.muzachio.moneytrail.PostgresIntegrationTest;
import io.github.muzachio.moneytrail.identity.UserSignedIn;
import io.github.muzachio.moneytrail.ledger.Account;
import io.github.muzachio.moneytrail.ledger.LedgerOwner;
import io.github.muzachio.moneytrail.ledger.LedgerService;
import io.github.muzachio.moneytrail.shared.DomainException;
import io.github.muzachio.moneytrail.shared.Money;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * POST /v1/invoices/parse, POST /v1/invoices and GET /v1/invoices/{id} (ADR-0019): a scanned
 * receipt becomes a draft, then a transaction recorded through {@code personal} with the receipt as
 * its origin, and each person's merchant memory fills the next draft. Every code here is invented
 * ({@link ReceiptCodes}).
 */
@AutoConfigureMockMvc
class ReceiptsApiTests extends PostgresIntegrationTest {

    private static final String PARSE = "/v1/invoices/parse";
    private static final String INVOICES = "/v1/invoices";
    private static final Currency EUR = Currency.getInstance("EUR");

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private LedgerService ledger;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Receipts receipts;

    @Autowired
    private ReceiptStore store;

    private UUID ana;
    private UUID checking;
    private UUID food;
    private UUID leisure;
    private UUID refunds;

    @BeforeEach
    void signInAnaWithAnAccount() {
        ana = signedInUser();
        checking = createAccount(ana);
        food = categoryOf(ana, "food");
        leisure = categoryOf(ana, "leisure");
        refunds = categoryOf(ana, "refunds");
    }

    @Test
    void draftsAnInvoiceOfANewMerchantWithItsTaxIdAsTheDescriptionAndWritesNothing() {
        var draft = assertThat(parse(ana, invoice("FT A/1"))).hasStatusOk().bodyJson();

        draft.extractingPath("$.type").isEqualTo("EXPENSE");
        draft.extractingPath("$.amount").isEqualTo(Map.of("amountMinor", 1250, "currency", "EUR"));
        draft.extractingPath("$.tax").isEqualTo(Map.of("amountMinor", 234, "currency", "EUR"));
        draft.extractingPath("$.occurredOn").isEqualTo("2026-12-16");
        draft.extractingPath("$.description").isEqualTo(MERCHANT);
        draft.extractingPath("$.merchantTaxId").isEqualTo(MERCHANT);
        draft.extractingPath("$.documentType").isEqualTo("FT");
        draft.extractingPath("$.documentId").isEqualTo("FT A/1");
        draft.extractingPath("$.atcud").isEqualTo("JJ37MKLN-6");
        draft.doesNotHavePath("$.categoryId");
        draft.doesNotHavePath("$.recorded");
        assertThat(writtenFor(ana)).isEqualTo(new Written(0, 0, 0));
    }

    /** Money that came back: an income, in the person's Refunds category by default. */
    @Test
    void draftsACreditNoteAsAnIncomeInRefunds() {
        var draft = assertThat(parse(ana, creditNote("NC A/1"))).hasStatusOk().bodyJson();

        draft.extractingPath("$.type").isEqualTo("INCOME");
        draft.extractingPath("$.amount.amountMinor").isEqualTo(499);
        draft.extractingPath("$.documentType").isEqualTo("NC");
        draft.extractingPath("$.categoryId").isEqualTo(refunds.toString());
    }

    @Test
    void refusesATextThatIsNotAReceiptWithTheParsersCode() {
        assertProblem(
                parse(ana, invoice("FT A/1").replace("*E:N*", "*E:A*")),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "receipt_qr_document_not_normal");
        assertProblem(parse(ana, "not a receipt"), HttpStatus.UNPROCESSABLE_CONTENT, "receipt_qr_unreadable");
        assertProblem(
                create(ana, newKey(), body(invoice("FT A/1").replace("*O:12.50", "*O:0.00"), checking, food, "Shop")),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "receipt_qr_total_not_above_zero");
        assertThat(writtenFor(ana)).isEqualTo(new Written(0, 0, 0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"qrCode\": \"\"}", "{\"qrCode\": null}"})
    void refusesAMissingOrEmptyCode(String body) {
        assertProblem(
                mvc.post()
                        .uri(PARSE)
                        .with(user(ana.toString()))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .exchange(),
                HttpStatus.BAD_REQUEST,
                "bad_request");
    }

    @Test
    void recordsAnInvoiceAsAnExpenseWithTheReceiptAsItsOrigin() {
        MvcTestResult created = create(ana, newKey(), body(invoice("FT A/1"), checking, food, "  Corner shop  "));

        var receipt = assertThat(created)
                .hasStatus(HttpStatus.CREATED)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .bodyJson();
        receipt.extractingPath("$.merchantTaxId").isEqualTo(MERCHANT);
        receipt.extractingPath("$.documentType").isEqualTo("FT");
        receipt.extractingPath("$.documentId").isEqualTo("FT A/1");
        receipt.extractingPath("$.atcud").isEqualTo("JJ37MKLN-6");
        receipt.extractingPath("$.issuedOn").isEqualTo("2026-12-16");
        receipt.extractingPath("$.tax").isEqualTo(Map.of("amountMinor", 234, "currency", "EUR"));
        receipt.extractingPath("$.total").isEqualTo(Map.of("amountMinor", 1250, "currency", "EUR"));
        receipt.extractingPath("$.recordedAt").isNotNull();
        UUID receiptId = idOf(created, "$.id");
        UUID transactionId = idOf(created, "$.transactionId");

        var transaction =
                assertThat(getTransaction(ana, transactionId)).hasStatusOk().bodyJson();
        transaction.extractingPath("$.transaction.type").isEqualTo("EXPENSE");
        transaction.extractingPath("$.transaction.amount.amountMinor").isEqualTo(1250);
        transaction.extractingPath("$.transaction.occurredOn").isEqualTo("2026-12-16");
        transaction.extractingPath("$.transaction.description").isEqualTo("Corner shop");
        transaction.extractingPath("$.transaction.categoryId").isEqualTo(food.toString());
        transaction.extractingPath("$.transaction.accountId").isEqualTo(checking.toString());
        transaction
                .extractingPath("$.transaction.origin")
                .isEqualTo(Map.of("kind", "RECEIPT", "sourceId", receiptId.toString()));
        assertThat(ledger.balance(checking)).isEqualTo(eur(100000 - 1250));

        assertThat(get(ana, receiptId)).hasStatusOk().bodyJson().isEqualTo(bodyOf(created));
        assertThat(writtenFor(ana)).isEqualTo(new Written(1, 1, 1));
    }

    /** A receipt paid partly in cash: the transaction takes what was chosen, the receipt what the code said. */
    @Test
    void keepsWhatTheCodeSaidWhenTheAmountAndTheDayAreChanged() {
        MvcTestResult created = create(ana, newKey(), """
                {"qrCode": "%s", "accountId": "%s", "categoryId": "%s", "description": "Corner shop",
                 "amount": {"amountMinor": 1000, "currency": "EUR"}, "occurredOn": "2026-12-18"}""".formatted(invoice("FT A/1"), checking, food));

        var receipt = assertThat(created).hasStatus(HttpStatus.CREATED).bodyJson();
        receipt.extractingPath("$.total.amountMinor").isEqualTo(1250);
        receipt.extractingPath("$.issuedOn").isEqualTo("2026-12-16");
        var transaction = assertThat(getTransaction(ana, idOf(created, "$.transactionId")))
                .hasStatusOk()
                .bodyJson();
        transaction.extractingPath("$.transaction.amount.amountMinor").isEqualTo(1000);
        transaction.extractingPath("$.transaction.occurredOn").isEqualTo("2026-12-18");
    }

    @Test
    void refusesAnAmountInACurrencyItDoesNotKnow() {
        assertProblem(
                create(ana, newKey(), """
                        {"qrCode": "%s", "accountId": "%s", "categoryId": "%s", "description": "Corner shop",
                         "amount": {"amountMinor": 1000, "currency": "XYZ"}}""".formatted(invoice("FT A/1"), checking, food)),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "currency_mismatch");
        assertThat(writtenFor(ana)).isEqualTo(new Written(0, 0, 0));
    }

    @Test
    void recordsACreditNoteAsAnIncome() {
        MvcTestResult created = create(ana, newKey(), body(creditNote("NC A/1"), checking, refunds, "Corner shop"));

        assertThat(created)
                .hasStatus(HttpStatus.CREATED)
                .bodyJson()
                .extractingPath("$.documentType")
                .isEqualTo("NC");
        var transaction = assertThat(getTransaction(ana, idOf(created, "$.transactionId")))
                .hasStatusOk()
                .bodyJson();
        transaction.extractingPath("$.transaction.type").isEqualTo("INCOME");
        transaction.extractingPath("$.transaction.amount.amountMinor").isEqualTo(499);
        transaction.extractingPath("$.transaction.categoryId").isEqualTo(refunds.toString());
        assertThat(ledger.balance(checking)).isEqualTo(eur(100000 + 499));
    }

    /** personal's refusals answer as POST /v1/transactions would, and roll everything back. */
    @Test
    void refusesWhatPersonalRefusesAndWritesNothing() {
        assertProblem(
                create(ana, newKey(), body(creditNote("NC A/1"), checking, food, "Corner shop")),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "category_kind_mismatch");
        archive(food);
        assertProblem(
                create(ana, newKey(), body(invoice("FT A/1"), checking, food, "Corner shop")),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "category_archived");
        assertProblem(
                create(ana, newKey(), body(invoice("FT A/1"), UUID.randomUUID(), leisure, "Corner shop")),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "account_not_found");
        assertProblem(
                create(ana, newKey(), body(invoice("FT A/1"), checking, leisure, " ")),
                HttpStatus.BAD_REQUEST,
                "bad_request");
        assertThat(writtenFor(ana)).isEqualTo(new Written(0, 0, 0));
    }

    @Test
    void theNextDraftOfTheMerchantComesWithTheNameAndCategoryLastSaved() {
        record(ana, invoice("FT A/1"), food, "Corner shop");

        var second = assertThat(parse(ana, invoice("FT A/2"))).hasStatusOk().bodyJson();
        second.extractingPath("$.description").isEqualTo("Corner shop");
        second.extractingPath("$.categoryId").isEqualTo(food.toString());

        record(ana, invoice("FT A/2"), leisure, "Corner grocer");
        var third = assertThat(parse(ana, invoice("FT A/3"))).hasStatusOk().bodyJson();
        third.extractingPath("$.description").isEqualTo("Corner grocer");
        third.extractingPath("$.categoryId").isEqualTo(leisure.toString());

        var otherMerchant = assertThat(parse(ana, code(OTHER_MERCHANT, "FS", "FS 1/1", "20261216", "0.23", "1.23")))
                .hasStatusOk()
                .bodyJson();
        otherMerchant.extractingPath("$.description").isEqualTo(OTHER_MERCHANT);
        otherMerchant.doesNotHavePath("$.categoryId");
    }

    /**
     * A credit note's category, Refunds, says nothing about what the shop sells: its name is
     * remembered, its category is not, and the next invoice still starts from the last invoice's.
     */
    @Test
    void aCreditNoteRemembersTheNameButNotItsCategory() {
        record(ana, invoice("FT A/1"), food, "Corner shop");
        record(ana, creditNote("NC A/1"), refunds, "Corner shop returns");

        var invoice = assertThat(parse(ana, invoice("FT A/2"))).hasStatusOk().bodyJson();
        invoice.extractingPath("$.description").isEqualTo("Corner shop returns");
        invoice.extractingPath("$.categoryId").isEqualTo(food.toString());
        var creditNote =
                assertThat(parse(ana, creditNote("NC A/2"))).hasStatusOk().bodyJson();
        creditNote.extractingPath("$.categoryId").isEqualTo(refunds.toString());
    }

    @Test
    void anArchivedCategoryIsNotSuggested() {
        record(ana, invoice("FT A/1"), food, "Corner shop");
        archive(food);
        archive(refunds);

        var invoice = assertThat(parse(ana, invoice("FT A/2"))).hasStatusOk().bodyJson();
        invoice.extractingPath("$.description").isEqualTo("Corner shop");
        invoice.doesNotHavePath("$.categoryId");
        assertThat(parse(ana, creditNote("NC A/1"))).hasStatusOk().bodyJson().doesNotHavePath("$.categoryId");
    }

    /** One person's name for a shop is theirs, and where they shop is nobody else's business. */
    @Test
    void eachPersonHasAMemoryOfTheirOwn() {
        record(ana, invoice("FT A/1"), food, "Corner shop");
        UUID bea = signedInUser();

        var draft = assertThat(parse(bea, invoice("FT A/1"))).hasStatusOk().bodyJson();
        draft.extractingPath("$.description").isEqualTo(MERCHANT);
        draft.doesNotHavePath("$.categoryId");
        draft.doesNotHavePath("$.recorded");
    }

    @Test
    void aReceiptRecordedAlreadyIsSaidInTheDraftAndRefused() {
        MvcTestResult first = record(ana, invoice("FT A/1"), food, "Corner shop");

        var draft = assertThat(parse(ana, invoice("FT A/1"))).hasStatusOk().bodyJson();
        draft.extractingPath("$.recorded")
                .isEqualTo(Map.of("receiptId", read(first, "$.id"), "transactionId", read(first, "$.transactionId")));
        // Whatever else the code says, the merchant and the document id make it the same receipt.
        String again = invoice("FT A/1").replace("*O:12.50", "*O:13.00");
        MvcTestResult refused = create(ana, newKey(), body(again, checking, leisure, "Corner shop"));
        assertProblem(refused, HttpStatus.CONFLICT, "receipt_already_recorded");
        assertThat(read(refused, "$.detail")).contains(read(first, "$.transactionId"));
        assertThat(writtenFor(ana)).isEqualTo(new Written(1, 1, 1));
        assertThat(parse(ana, invoice("FT A/2"))).hasStatusOk().bodyJson().doesNotHavePath("$.recorded");
    }

    /** An edit keeps the receipt as the origin of its correction, so the receipt is still recorded. */
    @Test
    void aReceiptWhoseTransactionWasEditedIsStillRecorded() {
        UUID transaction = idOf(record(ana, invoice("FT A/1"), food, "Corner shop"), "$.transactionId");
        MvcTestResult edited =
                post(ana, "/v1/transactions/" + transaction + "/reverse", newKey(), """
                {"replacement": {"type": "EXPENSE", "amount": {"amountMinor": 1100, "currency": "EUR"},
                 "occurredOn": "2026-12-16", "description": "Corner shop", "categoryId": "%s", "accountId": "%s"}}""".formatted(food, checking));
        assertThat(edited).hasStatusOk();
        String correction = read(edited, "$.transaction.id");

        assertThat(parse(ana, invoice("FT A/1")))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.recorded.transactionId")
                .isEqualTo(correction);
        assertProblem(
                create(ana, newKey(), body(invoice("FT A/1"), checking, food, "Corner shop")),
                HttpStatus.CONFLICT,
                "receipt_already_recorded");
    }

    /** Reversing the transaction undid the receipt: it may be recorded again, as a new receipt. */
    @Test
    void onceItsTransactionIsReversedTheReceiptCanBeRecordedAgain() {
        MvcTestResult first = record(ana, invoice("FT A/1"), food, "Corner shop");
        assertThat(post(ana, "/v1/transactions/" + read(first, "$.transactionId") + "/reverse", newKey(), null))
                .hasStatusOk();

        assertThat(parse(ana, invoice("FT A/1"))).hasStatusOk().bodyJson().doesNotHavePath("$.recorded");
        MvcTestResult again = record(ana, invoice("FT A/1"), food, "Corner shop");

        assertThat(read(again, "$.id")).isNotEqualTo(read(first, "$.id"));
        assertThat(parse(ana, invoice("FT A/1")))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.recorded")
                .isEqualTo(Map.of("receiptId", read(again, "$.id"), "transactionId", read(again, "$.transactionId")));
        assertThat(get(ana, idOf(first, "$.id")))
                .as("a receipt whose transaction was reversed is still there")
                .hasStatusOk();
        assertThat(ledger.balance(checking)).isEqualTo(eur(100000 - 1250));
    }

    /** Telling Bea that Ana recorded the same receipt would tell her what Ana bought. */
    @Test
    void onlyThePersonsOwnReceiptsCount() {
        record(ana, invoice("FT A/1"), food, "Corner shop");
        UUID bea = signedInUser();
        UUID beasAccount = createAccount(bea);

        assertThat(parse(bea, invoice("FT A/1"))).hasStatusOk().bodyJson().doesNotHavePath("$.recorded");
        assertThat(create(bea, newKey(), body(invoice("FT A/1"), beasAccount, categoryOf(bea, "food"), "Shop")))
                .hasStatus(HttpStatus.CREATED);
    }

    @Test
    void aRetriedPostRecordsTheReceiptOnce() {
        String key = newKey();
        String request = body(invoice("FT A/1"), checking, food, "Corner shop");

        MvcTestResult first = create(ana, key, request);
        MvcTestResult retry = create(ana, key, request);

        assertThat(first).hasStatus(HttpStatus.CREATED);
        assertThat(retry).hasStatus(HttpStatus.CREATED);
        assertThat(bodyOf(retry)).isEqualTo(bodyOf(first));
        assertThat(writtenFor(ana)).isEqualTo(new Written(1, 1, 1));
        assertProblem(
                create(ana, key, body(invoice("FT A/2"), checking, food, "Corner shop")),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "idempotency_key_reused");
        assertProblem(create(ana, null, request), HttpStatus.BAD_REQUEST, "bad_request");
        assertThat(writtenFor(ana)).isEqualTo(new Written(1, 1, 1));
    }

    @Test
    void anUnknownReceiptIsNotFound() {
        assertProblem(get(ana, UUID.randomUUID()), HttpStatus.NOT_FOUND, "receipt_not_found");
        assertThat(mvc.get().uri(INVOICES + "/" + UUID.randomUUID())).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    /**
     * Two saves of one receipt at the same moment, each with its own key: both wait for the receipt's
     * lock, which the test holds first so that they really meet there. The first to get it records
     * the receipt; the second then finds it and is refused.
     */
    @Test
    void twoSavesOfOneReceiptAtOnceRecordItOnce() throws Exception {
        Choice choice = new Choice(checking, food, "Corner shop", null, null);
        ExecutorService threads = Executors.newFixedThreadPool(2);
        List<Future<StoredReceipt>> saves = new ArrayList<>();
        try {
            transactions.executeWithoutResult(status -> {
                store.lock(ana, MERCHANT, "FT A/1");
                for (int i = 0; i < 2; i++) {
                    saves.add(threads.submit(
                            () -> transactions.execute(inner -> receipts.record(ana, invoice("FT A/1"), choice))));
                }
                await().atMost(Duration.ofSeconds(30)).until(() -> waitingForAnAdvisoryLock() == 2);
            });
            List<String> outcomes = new ArrayList<>();
            for (Future<StoredReceipt> save : saves) {
                try {
                    save.get(1, TimeUnit.MINUTES);
                    outcomes.add("recorded");
                } catch (ExecutionException e) {
                    outcomes.add(e.getCause() instanceof DomainException refusal ? refusal.code() : e.toString());
                }
            }
            assertThat(outcomes).containsExactlyInAnyOrder("recorded", "receipt_already_recorded");
        } finally {
            threads.shutdownNow();
        }
        assertThat(writtenFor(ana)).isEqualTo(new Written(1, 1, 1));
    }

    private long waitingForAnAdvisoryLock() {
        return jdbc.sql("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted")
                .query(Long.class)
                .single();
    }

    /** How many receipts, merchants and journal entries (opening balances aside) a person has. */
    private record Written(long receipts, long merchants, long entries) {}

    private Written writtenFor(UUID userId) {
        return new Written(
                count("SELECT count(*) FROM receipts WHERE user_id = :userId", userId),
                count("SELECT count(*) FROM merchants WHERE user_id = :userId", userId),
                count("""
                        SELECT count(*) FROM journal_entries entry
                        JOIN ledgers ledger ON ledger.id = entry.ledger_id
                        WHERE ledger.owner_type = 'USER' AND ledger.owner_id = :userId
                          AND NOT EXISTS (SELECT 1 FROM postings posting
                                          JOIN accounts account ON account.id = posting.account_id
                                          WHERE posting.entry_id = entry.id AND account.kind = 'EQUITY')""", userId));
    }

    private long count(String sql, UUID userId) {
        return jdbc.sql(sql).param("userId", userId).query(Long.class).single();
    }

    private UUID signedInUser() {
        UUID userId = jdbc.sql("INSERT INTO users (email, name) VALUES (:email, 'Receipts Test') RETURNING id")
                .param("email", "receipts-" + UUID.randomUUID() + "@example.com")
                .query(UUID.class)
                .single();
        transactions.executeWithoutResult(status -> events.publishEvent(new UserSignedIn(userId)));
        return userId;
    }

    /** A checking account with 1,000.00 in it. */
    private UUID createAccount(UUID userId) {
        MvcTestResult created = post(userId, "/v1/accounts", newKey(), """
                {"name": "Everyday checking", "type": "CHECKING", "currency": "EUR",
                 "openingBalance": {"amountMinor": 100000, "currency": "EUR"}}""");
        assertThat(created).hasStatus(HttpStatus.CREATED);
        return idOf(created, "$.id");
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

    private void archive(UUID categoryId) {
        assertThat(mvc.patch()
                        .uri("/v1/categories/" + categoryId)
                        .with(user(ana.toString()))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"archived\": true}"))
                .hasStatusOk();
    }

    /** Ana records the receipt from her checking account. */
    private MvcTestResult record(UUID userId, String qrCode, UUID categoryId, String description) {
        MvcTestResult created = create(userId, newKey(), body(qrCode, checking, categoryId, description));
        assertThat(created).hasStatus(HttpStatus.CREATED);
        return created;
    }

    private static String body(String qrCode, UUID accountId, UUID categoryId, String description) {
        return """
                {"qrCode": "%s", "accountId": "%s", "categoryId": "%s", "description": "%s"}""".formatted(qrCode, accountId, categoryId, description);
    }

    private MvcTestResult parse(UUID userId, String qrCode) {
        return mvc.post()
                .uri(PARSE)
                .with(user(userId.toString()))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"qrCode\": \"" + qrCode + "\"}")
                .exchange();
    }

    private MvcTestResult create(UUID userId, @Nullable String idempotencyKey, String body) {
        return post(userId, INVOICES, idempotencyKey, body);
    }

    private MvcTestResult get(UUID userId, UUID receiptId) {
        return mvc.get()
                .uri(INVOICES + "/" + receiptId)
                .with(user(userId.toString()))
                .exchange();
    }

    private MvcTestResult getTransaction(UUID userId, UUID transactionId) {
        return mvc.get()
                .uri("/v1/transactions/" + transactionId)
                .with(user(userId.toString()))
                .exchange();
    }

    /** Without a body when {@code body} is null, as a client sends a plain reversal. */
    private MvcTestResult post(UUID userId, String uri, @Nullable String idempotencyKey, @Nullable String body) {
        var request = mvc.post().uri(uri).with(user(userId.toString())).with(csrf());
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return request.exchange();
    }

    private static void assertProblem(MvcTestResult result, HttpStatus status, String code) {
        assertThat(result)
                .hasStatus(status)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson()
                .extractingPath("$.code")
                .isEqualTo(code);
    }

    private static UUID idOf(MvcTestResult result, String path) {
        return UUID.fromString(read(result, path));
    }

    private static String read(MvcTestResult result, String path) {
        return JsonPath.read(bodyOf(result), path);
    }

    private static String bodyOf(MvcTestResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    private static Money eur(long minor) {
        return new Money(minor, EUR);
    }

    private static String newKey() {
        return UUID.randomUUID().toString();
    }
}
