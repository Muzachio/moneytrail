package io.github.muzachio.moneytrail.recurring.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.jayway.jsonpath.JsonPath;
import io.github.muzachio.moneytrail.PostgresIntegrationTest;
import io.github.muzachio.moneytrail.identity.UserSignedIn;
import io.github.muzachio.moneytrail.ledger.Account;
import io.github.muzachio.moneytrail.ledger.LedgerOwner;
import io.github.muzachio.moneytrail.ledger.LedgerService;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
 * What the daily job records ({@link DueOccurrences}, which {@link DueOccurrencesJob} runs at 03:00
 * UTC): each occurrence on its day, the days missed while the app was down, nothing twice, and a rule
 * that fails stops none of the others. The test runs it for days after today, as the job would on
 * those days; it runs over every rule in the database, other tests' included, so it only looks at
 * Ana's.
 */
@AutoConfigureMockMvc
class DueOccurrencesTests extends PostgresIntegrationTest {

    @Autowired
    private DueOccurrences job;

    @Autowired
    private RuleStore store;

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

    private LocalDate today;
    private UUID ana;
    private UUID checking;
    private UUID card;
    private UUID food;
    private UUID transport;

    @BeforeEach
    void signInAnaWithTwoAccounts() {
        today = RecurringRules.today();
        ana = signedInUser();
        checking = createAccount("Everyday checking");
        card = createAccount("Old debit card");
        food = categoryOf("food");
        transport = categoryOf("transport");
    }

    @Test
    void recordsEachOccurrenceOnItsDay() {
        UUID rule = weekly(food, checking, today);

        job.recordDueBy(today.plusDays(6));
        assertThat(occurrencesOf(rule)).containsExactly(today);

        job.recordDueBy(today.plusWeeks(1));
        assertThat(occurrencesOf(rule)).containsExactly(today, today.plusWeeks(1));
        var recorded = assertThat(getRule(rule)).hasStatusOk().bodyJson();
        recorded.extractingPath("$.status").isEqualTo("ACTIVE");
        recorded.extractingPath("$.nextOn").isEqualTo(today.plusWeeks(2).toString());
    }

    @Test
    void catchesUpTheDaysMissedWhileTheAppWasDown() {
        UUID rule = weekly(food, checking, today);

        job.recordDueBy(today.plusWeeks(3));

        assertThat(occurrencesOf(rule))
                .containsExactly(today, today.plusWeeks(1), today.plusWeeks(2), today.plusWeeks(3));
        assertThat(transactionsOf(ana)).isEqualTo(4);
    }

    @Test
    void runningItTwiceRecordsNothingTwice() {
        UUID rule = weekly(food, checking, today);

        job.recordDueBy(today.plusWeeks(2));
        job.recordDueBy(today.plusWeeks(2));

        assertThat(occurrencesOf(rule)).containsExactly(today, today.plusWeeks(1), today.plusWeeks(2));
        assertThat(transactionsOf(ana)).isEqualTo(3);
        assertThat(ledger.balance(checking).minor()).isEqualTo(100000 - 3 * 1000);
    }

    /**
     * An archived account or category pauses its rule with personal's code, which the app shows,
     * instead of failing every night; the other rules are recorded all the same.
     */
    @Test
    void anOccurrenceThatCanNoLongerBeRecordedPausesItsRule() {
        UUID onTheCard = weekly(food, card, today);
        UUID taxi = weekly(transport, checking, today);
        UUID groceries = weekly(food, checking, today);
        archive("/v1/accounts/" + card);
        archive("/v1/categories/" + transport);

        job.recordDueBy(today.plusWeeks(1));

        assertPausedBecause(onTheCard, "account_archived");
        assertPausedBecause(taxi, "category_archived");
        assertThat(occurrencesOf(onTheCard)).containsExactly(today);
        assertThat(occurrencesOf(taxi)).containsExactly(today);
        assertThat(occurrencesOf(groceries)).containsExactly(today, today.plusWeeks(1));

        job.recordDueBy(today.plusWeeks(2));
        assertThat(occurrencesOf(onTheCard)).as("a paused rule records nothing").containsExactly(today);
    }

    /**
     * A failure that is not personal's refusal, here a day the rule has recorded already as far as the
     * table knows, rolls that rule back alone. It stays due, and the next run tries it again.
     */
    @Test
    void aRuleThatFailsStopsNoneOfTheOthersAndIsTriedAgainOnTheNextRun() {
        UUID failing = weekly(food, checking, today);
        UUID other = weekly(transport, checking, today);
        UUID someEntry = idOf(post("/v1/transactions", """
                {"type": "EXPENSE", "amount": {"amountMinor": 250, "currency": "EUR"}, "occurredOn": "%s",
                 "description": "Coffee", "categoryId": "%s", "accountId": "%s"}""".formatted(today, food, checking)));
        jdbc.sql("INSERT INTO recurring_occurrences (rule_id, occurs_on, entry_id) VALUES (:rule, :day, :entry)")
                .param("rule", failing)
                .param("day", today.plusWeeks(1))
                .param("entry", someEntry)
                .update();
        long before = transactionsOf(ana);

        job.recordDueBy(today.plusWeeks(1));

        assertThat(occurrencesOf(other)).containsExactly(today, today.plusWeeks(1));
        assertThat(transactionsOf(ana))
                .as("the failing rule's entry was rolled back")
                .isEqualTo(before + 1);
        var failed = assertThat(getRule(failing)).hasStatusOk().bodyJson();
        failed.extractingPath("$.status").isEqualTo("ACTIVE");
        failed.extractingPath("$.nextOn").isEqualTo(today.plusWeeks(1).toString());

        jdbc.sql("DELETE FROM recurring_occurrences WHERE entry_id = :entry")
                .param("entry", someEntry)
                .update();
        job.recordDueBy(today.plusWeeks(1));
        assertThat(occurrencesOf(failing)).containsExactly(today, today.plusWeeks(1));
    }

    /** The person chose another account after the refusal: the stale refusal pauses nothing. */
    @Test
    void aRuleChangedSinceItWasRefusedIsNotPaused() {
        UUID rule = weekly(food, card, today.plusWeeks(1));
        int refusedAt = store.find(ana, rule).orElseThrow().version();
        assertThat(patch(rule, "{\"accountId\": \"%s\"}".formatted(checking))).hasStatusOk();

        assertThat(store.pauseUnchanged(rule, refusedAt, "account_archived")).isFalse();
        assertThat(getRule(rule))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.status")
                .isEqualTo("ACTIVE");

        int now = store.find(ana, rule).orElseThrow().version();
        assertThat(store.pauseUnchanged(rule, now, "account_archived")).isTrue();
        assertPausedBecause(rule, "account_archived");
    }

    /** A recorded occurrence is an ordinary transaction: reversing it does not make the rule record it again. */
    @Test
    void reversingAnOccurrenceDoesNotBringItBack() {
        UUID rule = weekly(food, checking, today);
        UUID occurrence = entryOf(rule, today);
        assertThat(post("/v1/transactions/" + occurrence + "/reverse", null)).hasStatusOk();

        job.recordDueBy(today);
        job.recordDueBy(today.plusDays(6));

        assertThat(occurrencesOf(rule)).containsExactly(today);
        assertThat(ledger.balance(checking).minor()).isEqualTo(100000);
        job.recordDueBy(today.plusWeeks(1));
        assertThat(occurrencesOf(rule)).containsExactly(today, today.plusWeeks(1));
    }

    @Test
    void theNextOccurrencesRecordWhatTheRuleSaysNow() {
        UUID rule = weekly(food, checking, today);
        assertThat(patch(rule, """
                        {"amount": {"amountMinor": 1200, "currency": "EUR"}, "description": "Bigger box"}""")).hasStatusOk();

        job.recordDueBy(today.plusWeeks(1));

        assertThat(amountOf(entryOf(rule, today))).isEqualTo(1000);
        assertThat(amountOf(entryOf(rule, today.plusWeeks(1)))).isEqualTo(1200);
        assertThat(ledger.balance(checking).minor()).isEqualTo(100000 - 1000 - 1200);
    }

    @Test
    void pausedAndEndedRulesRecordNothing() {
        UUID paused = weekly(food, checking, today);
        assertThat(patch(paused, "{\"paused\": true}")).hasStatusOk();
        UUID ended = weekly(food, checking, today);
        assertThat(patch(ended, "{\"endsOn\": \"%s\"}".formatted(today.plusDays(3))))
                .hasStatusOk();

        job.recordDueBy(today.plusWeeks(4));

        assertThat(occurrencesOf(paused)).containsExactly(today);
        assertThat(occurrencesOf(ended)).containsExactly(today);
    }

    private void assertPausedBecause(UUID rule, String code) {
        var paused = assertThat(getRule(rule)).hasStatusOk().bodyJson();
        paused.extractingPath("$.status").isEqualTo("PAUSED");
        paused.extractingPath("$.pausedBecause").isEqualTo(code);
        paused.extractingPath("$.pausedAt").isNotNull();
    }

    /** 10.00 every week from {@code startsOn}, made through the API, which records what is due by today. */
    private UUID weekly(UUID categoryId, UUID accountId, LocalDate startsOn) {
        return idOf(post("/v1/recurring-rules", """
                {"type": "EXPENSE", "amount": {"amountMinor": 1000, "currency": "EUR"}, "description": "Veg box",
                 "categoryId": "%s", "accountId": "%s", "frequency": "WEEKLY", "startsOn": "%s"}""".formatted(categoryId, accountId, startsOn)));
    }

    private List<LocalDate> occurrencesOf(UUID ruleId) {
        return jdbc.sql("SELECT occurs_on FROM recurring_occurrences WHERE rule_id = :rule ORDER BY occurs_on")
                .param("rule", ruleId)
                .query((row, rowNumber) -> row.getObject("occurs_on", LocalDate.class))
                .list();
    }

    private UUID entryOf(UUID ruleId, LocalDate day) {
        return jdbc.sql("SELECT entry_id FROM recurring_occurrences WHERE rule_id = :rule AND occurs_on = :day")
                .param("rule", ruleId)
                .param("day", day)
                .query((row, rowNumber) -> row.getObject("entry_id", UUID.class))
                .single();
    }

    private long amountOf(UUID entryId) {
        return jdbc.sql("SELECT amount_minor FROM postings WHERE entry_id = :entry AND amount_minor > 0")
                .param("entry", entryId)
                .query(Long.class)
                .single();
    }

    /** The person's journal entries, opening balances aside. */
    private long transactionsOf(UUID userId) {
        return jdbc.sql("""
                        SELECT count(*) FROM journal_entries entry
                        JOIN ledgers ledger ON ledger.id = entry.ledger_id
                        WHERE ledger.owner_type = 'USER' AND ledger.owner_id = :userId
                          AND NOT EXISTS (SELECT 1 FROM postings posting
                                          JOIN accounts account ON account.id = posting.account_id
                                          WHERE posting.entry_id = entry.id AND account.kind = 'EQUITY')""").param("userId", userId).query(Long.class).single();
    }

    private UUID signedInUser() {
        UUID userId = jdbc.sql("INSERT INTO users (email, name) VALUES (:email, 'Recurring Job Test') RETURNING id")
                .param("email", "recurring-job-" + UUID.randomUUID() + "@example.com")
                .query(UUID.class)
                .single();
        transactions.executeWithoutResult(status -> events.publishEvent(new UserSignedIn(userId)));
        return userId;
    }

    /** A checking account with 1,000.00 in it. */
    private UUID createAccount(String name) {
        return idOf(post("/v1/accounts", """
                {"name": "%s", "type": "CHECKING", "currency": "EUR",
                 "openingBalance": {"amountMinor": 100000, "currency": "EUR"}}""".formatted(name)));
    }

    private UUID categoryOf(String key) {
        UUID ledgerId = ledger.findLedger(LedgerOwner.user(ana)).orElseThrow().id();
        return ledger.accounts(ledgerId).stream()
                .filter(account -> key.equals(account.subtype()))
                .map(Account::id)
                .findFirst()
                .orElseThrow();
    }

    private void archive(String uri) {
        assertThat(mvc.patch()
                        .uri(uri)
                        .with(user(ana.toString()))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"archived\": true}"))
                .hasStatusOk();
    }

    private MvcTestResult getRule(UUID ruleId) {
        return mvc.get()
                .uri("/v1/recurring-rules/" + ruleId)
                .with(user(ana.toString()))
                .exchange();
    }

    private MvcTestResult patch(UUID ruleId, String body) {
        return mvc.patch()
                .uri("/v1/recurring-rules/" + ruleId)
                .with(user(ana.toString()))
                .with(csrf())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    /** Ana's, with a new {@code Idempotency-Key}; without a body when {@code body} is null. */
    private MvcTestResult post(String uri, @Nullable String body) {
        var request = mvc.post()
                .uri(uri)
                .with(user(ana.toString()))
                .with(csrf())
                .header("Idempotency-Key", UUID.randomUUID().toString());
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return request.exchange();
    }

    private static UUID idOf(MvcTestResult result) {
        assertThat(result).hasStatus(HttpStatus.CREATED);
        String body = new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }
}
