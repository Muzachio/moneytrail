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
import io.github.muzachio.moneytrail.shared.Money;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.Map;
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
 * GET and POST /v1/recurring-rules, GET and PATCH /v1/recurring-rules/{id} (ADR-0018): a rule
 * records every occurrence from its first day, the ones already due by the request that makes it,
 * through {@code personal}, with the rule as their origin. The days are relative to today, in
 * Europe/Lisbon, since the requests record what is due by today. The daily job is in
 * {@link DueOccurrencesTests}.
 */
@AutoConfigureMockMvc
class RecurringRulesApiTests extends PostgresIntegrationTest {

    private static final String RULES = "/v1/recurring-rules";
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

    private LocalDate today;
    private UUID ana;
    private UUID checking;
    private UUID savings;
    private UUID food;
    private UUID leisure;
    private UUID salary;

    @BeforeEach
    void signInAnaWithTwoAccounts() {
        today = RecurringRules.today();
        ana = signedInUser();
        checking = createAccount(ana, "Everyday checking", "CHECKING");
        savings = createAccount(ana, "Savings", "SAVINGS");
        food = categoryOf(ana, "food");
        leisure = categoryOf(ana, "leisure");
        salary = categoryOf(ana, "salary");
    }

    @Test
    void recordsTheOccurrencesAlreadyDueWhenARuleIsMade() {
        LocalDate startsOn = today.minusMonths(2);

        MvcTestResult created = create(ana, newKey(), expense(food, checking, 1500, "MONTHLY", startsOn, "  Rent  "));

        var rule = assertThat(created)
                .hasStatus(HttpStatus.CREATED)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .bodyJson();
        rule.extractingPath("$.type").isEqualTo("EXPENSE");
        rule.extractingPath("$.amount").isEqualTo(Map.of("amountMinor", 1500, "currency", "EUR"));
        rule.extractingPath("$.description").isEqualTo("Rent");
        rule.extractingPath("$.categoryId").isEqualTo(food.toString());
        rule.extractingPath("$.accountId").isEqualTo(checking.toString());
        rule.extractingPath("$.frequency").isEqualTo("MONTHLY");
        rule.extractingPath("$.startsOn").isEqualTo(startsOn.toString());
        rule.extractingPath("$.status").isEqualTo("ACTIVE");
        rule.extractingPath("$.nextOn").isEqualTo(startsOn.plusMonths(3).toString());
        rule.extractingPath("$.createdAt").isNotNull();
        rule.doesNotHavePath("$.endsOn");
        rule.doesNotHavePath("$.pausedAt");
        rule.doesNotHavePath("$.pausedBecause");
        rule.doesNotHavePath("$.fromAccountId");
        UUID ruleId = idOf(created);

        assertThat(occurrencesOf(ruleId)).containsExactly(startsOn, startsOn.plusMonths(1), startsOn.plusMonths(2));
        for (Occurrence occurrence : recordedBy(ruleId)) {
            var transaction = assertThat(getTransaction(ana, occurrence.entryId()))
                    .hasStatusOk()
                    .bodyJson();
            transaction.extractingPath("$.transaction.type").isEqualTo("EXPENSE");
            transaction.extractingPath("$.transaction.amount.amountMinor").isEqualTo(1500);
            transaction
                    .extractingPath("$.transaction.occurredOn")
                    .isEqualTo(occurrence.day().toString());
            transaction.extractingPath("$.transaction.description").isEqualTo("Rent");
            transaction.extractingPath("$.transaction.categoryId").isEqualTo(food.toString());
            transaction
                    .extractingPath("$.transaction.origin")
                    .isEqualTo(Map.of("kind", "RECURRING_RULE", "sourceId", ruleId.toString()));
        }
        assertThat(ledger.balance(checking)).isEqualTo(eur(100000 - 3 * 1500));
        assertThat(get(ana, ruleId)).hasStatusOk().bodyJson().isEqualTo(bodyOf(created));
    }

    /** Nothing is due yet, but the rule is checked as its first occurrence would be. */
    @Test
    void aRuleThatStartsLaterRecordsNothingYetButIsCheckedAtOnce() {
        LocalDate startsOn = today.plusDays(3);

        MvcTestResult created = create(ana, newKey(), expense(food, checking, 1399, "WEEKLY", startsOn, "Streaming"));

        var rule = assertThat(created).hasStatus(HttpStatus.CREATED).bodyJson();
        rule.extractingPath("$.status").isEqualTo("ACTIVE");
        rule.extractingPath("$.nextOn").isEqualTo(startsOn.toString());
        assertThat(occurrencesOf(idOf(created))).isEmpty();
        assertThat(transactionsOf(ana)).isZero();

        archive("/v1/categories/" + leisure);
        assertProblem(
                create(ana, newKey(), expense(leisure, checking, 1399, "WEEKLY", startsOn, "Streaming")),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "category_archived");
        assertThat(rulesOf(ana)).isEqualTo(1);
    }

    @Test
    void aRuleThatEndedBeforeTodayRecordsItsDaysAndHasEnded() {
        LocalDate startsOn = today.minusDays(21);
        LocalDate endsOn = today.minusDays(8);

        MvcTestResult created = create(ana, newKey(), """
                {"type": "EXPENSE", "amount": {"amountMinor": 900, "currency": "EUR"}, "description": "Swimming",
                 "categoryId": "%s", "accountId": "%s", "frequency": "WEEKLY", "startsOn": "%s", "endsOn": "%s"}""".formatted(leisure, checking, startsOn, endsOn));

        var rule = assertThat(created).hasStatus(HttpStatus.CREATED).bodyJson();
        rule.extractingPath("$.status").isEqualTo("ENDED");
        rule.extractingPath("$.endsOn").isEqualTo(endsOn.toString());
        rule.doesNotHavePath("$.nextOn");
        assertThat(occurrencesOf(idOf(created))).containsExactly(startsOn, startsOn.plusWeeks(1));
    }

    @Test
    void recordsIncomeAndTransfersToo() {
        MvcTestResult income = create(ana, newKey(), """
                {"type": "INCOME", "amount": {"amountMinor": 187499, "currency": "EUR"}, "description": "Salary",
                 "categoryId": "%s", "accountId": "%s", "frequency": "MONTHLY", "startsOn": "%s"}""".formatted(salary, checking, today));
        MvcTestResult transfer = create(ana, newKey(), transfer(checking, savings, today, "Monthly savings"));

        assertThat(income)
                .hasStatus(HttpStatus.CREATED)
                .bodyJson()
                .extractingPath("$.type")
                .isEqualTo("INCOME");
        var transferRule = assertThat(transfer).hasStatus(HttpStatus.CREATED).bodyJson();
        transferRule.extractingPath("$.type").isEqualTo("TRANSFER");
        transferRule.extractingPath("$.fromAccountId").isEqualTo(checking.toString());
        transferRule.extractingPath("$.toAccountId").isEqualTo(savings.toString());
        transferRule.doesNotHavePath("$.categoryId");
        transferRule.doesNotHavePath("$.accountId");
        assertThat(ledger.balance(checking)).isEqualTo(eur(100000 + 187499 - 20000));
        assertThat(ledger.balance(savings)).isEqualTo(eur(20000));
        assertThat(occurrencesOf(idOf(transfer))).containsExactly(today);
    }

    /** personal's refusals answer as POST /v1/transactions would, and roll everything back. */
    @Test
    void refusesWhatPersonalRefusesAndWritesNothing() {
        assertProblem(
                create(ana, newKey(), """
                        {"type": "INCOME", "amount": {"amountMinor": 100, "currency": "EUR"}, "description": "Pay",
                         "categoryId": "%s", "accountId": "%s", "frequency": "MONTHLY", "startsOn": "%s"}""".formatted(food, checking, today)),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "category_kind_mismatch");
        assertProblem(
                create(ana, newKey(), expense(food, UUID.randomUUID(), 100, "MONTHLY", today, "Rent")),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "account_not_found");
        assertProblem(
                create(
                        ana,
                        newKey(),
                        expense(food, checking, 100, "MONTHLY", today, "Rent").replace("\"EUR\"", "\"XYZ\"")),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "currency_mismatch");
        assertProblem(
                create(ana, newKey(), transfer(checking, checking, today, "Nowhere")),
                HttpStatus.BAD_REQUEST,
                "bad_request");
        assertProblem(
                create(ana, newKey(), expense(food, checking, 100, "MONTHLY", today, "\\u00a0")),
                HttpStatus.BAD_REQUEST,
                "bad_request");
        archive("/v1/accounts/" + savings);
        assertProblem(
                create(ana, newKey(), expense(food, savings, 100, "MONTHLY", today.minusMonths(1), "Rent")),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "account_archived");
        assertThat(rulesOf(ana)).isZero();
        assertThat(transactionsOf(ana)).isZero();
    }

    @Test
    void refusesThePropertiesOfAnotherType() {
        assertProblem(
                create(ana, newKey(), """
                        {"type": "EXPENSE", "amount": {"amountMinor": 100, "currency": "EUR"}, "description": "Rent",
                         "categoryId": "%s", "accountId": "%s", "toAccountId": "%s", "frequency": "MONTHLY",
                         "startsOn": "%s"}""".formatted(food, checking, savings, today)),
                HttpStatus.BAD_REQUEST,
                "bad_request");
        assertProblem(
                create(ana, newKey(), """
                        {"type": "TRANSFER", "amount": {"amountMinor": 100, "currency": "EUR"}, "description": "Save",
                         "categoryId": "%s", "fromAccountId": "%s", "toAccountId": "%s", "frequency": "MONTHLY",
                         "startsOn": "%s"}""".formatted(food, checking, savings, today)),
                HttpStatus.BAD_REQUEST,
                "bad_request");
        assertProblem(create(ana, newKey(), """
                        {"type": "EXPENSE", "amount": {"amountMinor": 100, "currency": "EUR"}, "description": "Rent",
                         "accountId": "%s", "frequency": "MONTHLY", "startsOn": "%s"}""".formatted(checking, today)), HttpStatus.BAD_REQUEST, "bad_request");
        assertProblem(
                create(ana, newKey(), expense(food, checking, 100, "DAILY", today, "Rent")),
                HttpStatus.BAD_REQUEST,
                "bad_request");
        assertThat(rulesOf(ana)).isZero();
    }

    /** A year back at most: what one request records at once stays small. */
    @Test
    void refusesDaysThatDoNotFit() {
        assertProblem(
                create(ana, newKey(), """
                        {"type": "EXPENSE", "amount": {"amountMinor": 100, "currency": "EUR"}, "description": "Rent",
                         "categoryId": "%s", "accountId": "%s", "frequency": "MONTHLY", "startsOn": "%s",
                         "endsOn": "%s"}""".formatted(food, checking, today, today.minusDays(1))),
                HttpStatus.BAD_REQUEST,
                "invalid_period");
        assertProblem(
                create(
                        ana,
                        newKey(),
                        expense(
                                food,
                                checking,
                                100,
                                "YEARLY",
                                today.minusYears(1).minusDays(1),
                                "Tax")),
                HttpStatus.BAD_REQUEST,
                "invalid_period");
        assertThat(rulesOf(ana)).isZero();

        MvcTestResult aYearBack =
                create(ana, newKey(), expense(food, checking, 100, "YEARLY", today.minusYears(1), "Insurance"));
        assertThat(aYearBack).hasStatus(HttpStatus.CREATED);
        assertThat(occurrencesOf(idOf(aYearBack))).hasSize(2);
    }

    @Test
    void aRetriedPostMakesTheRuleOnce() {
        String key = newKey();
        String request = expense(food, checking, 1500, "WEEKLY", today.minusWeeks(2), "Gym");

        MvcTestResult first = create(ana, key, request);
        MvcTestResult retry = create(ana, key, request);

        assertThat(first).hasStatus(HttpStatus.CREATED);
        assertThat(retry).hasStatus(HttpStatus.CREATED);
        assertThat(bodyOf(retry)).isEqualTo(bodyOf(first));
        assertThat(rulesOf(ana)).isEqualTo(1);
        assertThat(transactionsOf(ana)).isEqualTo(3);
        assertProblem(
                create(ana, key, expense(food, checking, 1600, "WEEKLY", today, "Gym")),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "idempotency_key_reused");
        assertProblem(create(ana, null, request), HttpStatus.BAD_REQUEST, "bad_request");
        assertThat(rulesOf(ana)).isEqualTo(1);
        assertThat(transactionsOf(ana)).isEqualTo(3);
    }

    @Test
    void listsTheUsersRulesInTheOrderTheyWereMade() {
        UUID rent = idOf(create(ana, newKey(), expense(food, checking, 65000, "MONTHLY", today.plusDays(1), "Rent")));
        UUID gym = idOf(create(ana, newKey(), expense(leisure, checking, 3990, "MONTHLY", today.plusDays(2), "Gym")));
        UUID bea = signedInUser();
        idOf(create(
                bea,
                newKey(),
                expense(categoryOf(bea, "food"), createAccount(bea, "Cash", "CASH"), 100, "WEEKLY", today, "Bread")));

        var list = assertThat(list(ana)).hasStatusOk().bodyJson();
        list.extractingPath("$.items[*].id").isEqualTo(List.of(rent.toString(), gym.toString()));
        list.extractingPath("$.items[0].description").isEqualTo("Rent");
        assertThat(list(signedInUser()))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.items")
                .isEqualTo(List.of());
    }

    @Test
    void anUnknownRuleIsNotFound() {
        assertProblem(get(ana, UUID.randomUUID()), HttpStatus.NOT_FOUND, "recurring_rule_not_found");
        assertProblem(
                patch(ana, UUID.randomUUID(), newKey(), "{\"paused\": true}"),
                HttpStatus.NOT_FOUND,
                "recurring_rule_not_found");
        assertThat(mvc.get().uri(RULES)).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    /** What was recorded is an ordinary transaction now: only the occurrences still to come change. */
    @Test
    void aChangeAppliesToTheOccurrencesNotRecordedYet() {
        LocalDate startsOn = today.minusMonths(1);
        UUID rule = idOf(create(ana, newKey(), expense(food, checking, 1500, "MONTHLY", startsOn, "Rent")));

        MvcTestResult changed = patch(ana, rule, newKey(), """
                {"amount": {"amountMinor": 1800, "currency": "EUR"}, "description": "Flat rent", "categoryId": "%s"}""".formatted(leisure));

        var body = assertThat(changed).hasStatusOk().bodyJson();
        body.extractingPath("$.amount.amountMinor").isEqualTo(1800);
        body.extractingPath("$.description").isEqualTo("Flat rent");
        body.extractingPath("$.categoryId").isEqualTo(leisure.toString());
        body.extractingPath("$.accountId").isEqualTo(checking.toString());
        body.extractingPath("$.nextOn").isEqualTo(startsOn.plusMonths(2).toString());
        assertThat(recordedBy(rule)).hasSize(2).allSatisfy(occurrence -> {
            var transaction = assertThat(getTransaction(ana, occurrence.entryId()))
                    .hasStatusOk()
                    .bodyJson();
            transaction.extractingPath("$.transaction.amount.amountMinor").isEqualTo(1500);
            transaction.extractingPath("$.transaction.description").isEqualTo("Rent");
        });
        assertThat(get(ana, rule)).hasStatusOk().bodyJson().isEqualTo(bodyOf(changed));
    }

    /**
     * Paused three weeks ago, as the test sets it, after recording the day four weeks ago: resuming
     * skips the three paused days and records today's at once, today being one of the rule's days.
     */
    @Test
    void pausingStopsTheRuleAndResumingRecordsFromTodayOn() {
        UUID rule = idOf(create(ana, newKey(), expense(food, checking, 1000, "WEEKLY", today.plusWeeks(1), "Lessons")));

        var paused = assertThat(patch(ana, rule, newKey(), "{\"paused\": true}"))
                .hasStatusOk()
                .bodyJson();
        paused.extractingPath("$.status").isEqualTo("PAUSED");
        paused.extractingPath("$.pausedAt").isNotNull();
        paused.doesNotHavePath("$.pausedBecause");
        paused.doesNotHavePath("$.nextOn");
        movedBack(rule, today.minusWeeks(4), today.minusWeeks(3));

        var resumed = assertThat(patch(ana, rule, newKey(), "{\"paused\": false}"))
                .hasStatusOk()
                .bodyJson();
        resumed.extractingPath("$.status").isEqualTo("ACTIVE");
        resumed.extractingPath("$.nextOn").isEqualTo(today.plusWeeks(1).toString());
        resumed.doesNotHavePath("$.pausedAt");
        assertThat(occurrencesOf(rule)).containsExactly(today);
        assertThat(transactionsOf(ana)).isEqualTo(1);
    }

    /**
     * The app paused the rule because its account was archived (as the job does, set here). A paused
     * rule records nothing, so it may keep that account while it is edited; it cannot take another
     * archived one, nor resume with it.
     */
    @Test
    void aRulePausedForAnArchivedAccountResumesOnlyWithAnotherOne() {
        UUID rule = idOf(create(ana, newKey(), expense(leisure, savings, 3990, "MONTHLY", today.plusDays(1), "Gym")));
        UUID oldCard = createAccount(ana, "Old debit card", "CHECKING");
        archive("/v1/accounts/" + savings);
        archive("/v1/accounts/" + oldCard);
        pausedByTheApp(rule, "account_archived");

        var paused = assertThat(get(ana, rule)).hasStatusOk().bodyJson();
        paused.extractingPath("$.status").isEqualTo("PAUSED");
        paused.extractingPath("$.pausedBecause").isEqualTo("account_archived");
        assertThat(patch(ana, rule, newKey(), "{\"description\": \"Gym membership\"}"))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.pausedBecause")
                .isEqualTo("account_archived");
        assertProblem(
                patch(ana, rule, newKey(), "{\"accountId\": \"%s\"}".formatted(oldCard)),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "account_archived");
        assertProblem(
                patch(ana, rule, newKey(), "{\"paused\": false}"),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "account_archived");

        var resumed = assertThat(patch(ana, rule, newKey(), """
                        {"accountId": "%s", "paused": false}""".formatted(checking)))
                .hasStatusOk()
                .bodyJson();
        resumed.extractingPath("$.status").isEqualTo("ACTIVE");
        resumed.extractingPath("$.accountId").isEqualTo(checking.toString());
        resumed.extractingPath("$.description").isEqualTo("Gym membership");
        resumed.doesNotHavePath("$.pausedBecause");
    }

    @Test
    void endingARuleOnTodayRecordsNothingAfterIt() {
        UUID rule = idOf(create(ana, newKey(), expense(food, checking, 500, "WEEKLY", today.minusWeeks(1), "Box")));

        var ended = assertThat(patch(ana, rule, newKey(), "{\"endsOn\": \"%s\"}".formatted(today)))
                .hasStatusOk()
                .bodyJson();
        ended.extractingPath("$.status").isEqualTo("ENDED");
        ended.extractingPath("$.endsOn").isEqualTo(today.toString());
        ended.doesNotHavePath("$.nextOn");
        assertProblem(
                patch(ana, rule, newKey(), "{\"endsOn\": \"%s\"}".formatted(today.minusDays(1))),
                HttpStatus.BAD_REQUEST,
                "invalid_period");

        var again = assertThat(patch(ana, rule, newKey(), "{\"noEnd\": true}"))
                .hasStatusOk()
                .bodyJson();
        again.extractingPath("$.status").isEqualTo("ACTIVE");
        again.extractingPath("$.nextOn").isEqualTo(today.plusWeeks(1).toString());
        again.doesNotHavePath("$.endsOn");
        assertThat(occurrencesOf(rule)).containsExactly(today.minusWeeks(1), today);
    }

    /** The days between its old end and today fell while it had ended: they are skipped. */
    @Test
    void movingTheEndOfAnEndedRuleStartsItAgainFromToday() {
        MvcTestResult created =
                create(ana, newKey(), """
                {"type": "EXPENSE", "amount": {"amountMinor": 700, "currency": "EUR"}, "description": "Cleaning",
                 "categoryId": "%s", "accountId": "%s", "frequency": "WEEKLY", "startsOn": "%s", "endsOn": "%s"}""".formatted(food, checking, today.minusWeeks(3), today.minusDays(15)));
        UUID rule = idOf(created);
        assertThat(occurrencesOf(rule)).containsExactly(today.minusWeeks(3));

        var again = assertThat(patch(ana, rule, newKey(), "{\"endsOn\": \"%s\"}".formatted(today.plusMonths(6))))
                .hasStatusOk()
                .bodyJson();

        again.extractingPath("$.status").isEqualTo("ACTIVE");
        again.extractingPath("$.nextOn").isEqualTo(today.plusWeeks(1).toString());
        assertThat(occurrencesOf(rule)).containsExactly(today.minusWeeks(3), today);
    }

    @Test
    void aRuleKeepsItsTypeAndAPatchNeedsSomethingToChange() {
        UUID expense = idOf(create(ana, newKey(), expense(food, checking, 500, "MONTHLY", today.plusDays(1), "Box")));
        UUID transfer = idOf(create(ana, newKey(), transfer(checking, savings, today.plusDays(1), "Savings")));
        String before = rulesSnapshot();

        assertProblem(
                patch(ana, expense, newKey(), "{\"toAccountId\": \"%s\"}".formatted(savings)),
                HttpStatus.BAD_REQUEST,
                "bad_request");
        assertProblem(
                patch(ana, transfer, newKey(), "{\"categoryId\": \"%s\"}".formatted(food)),
                HttpStatus.BAD_REQUEST,
                "bad_request");
        assertProblem(
                patch(ana, transfer, newKey(), "{\"toAccountId\": \"%s\"}".formatted(checking)),
                HttpStatus.BAD_REQUEST,
                "bad_request");
        assertProblem(patch(ana, expense, newKey(), "{}"), HttpStatus.BAD_REQUEST, "bad_request");
        assertProblem(patch(ana, expense, newKey(), "{\"noEnd\": false}"), HttpStatus.BAD_REQUEST, "bad_request");
        assertProblem(
                patch(ana, expense, newKey(), "{\"endsOn\": \"%s\", \"noEnd\": true}".formatted(today.plusYears(1))),
                HttpStatus.BAD_REQUEST,
                "bad_request");
        assertProblem(patch(ana, expense, null, "{\"paused\": true}"), HttpStatus.BAD_REQUEST, "bad_request");
        assertThat(rulesSnapshot()).isEqualTo(before);
    }

    private record Occurrence(LocalDate day, UUID entryId) {}

    private List<Occurrence> recordedBy(UUID ruleId) {
        return jdbc.sql(
                        "SELECT occurs_on, entry_id FROM recurring_occurrences WHERE rule_id = :rule ORDER BY occurs_on")
                .param("rule", ruleId)
                .query((row, rowNumber) -> new Occurrence(
                        row.getObject("occurs_on", LocalDate.class), row.getObject("entry_id", UUID.class)))
                .list();
    }

    private List<LocalDate> occurrencesOf(UUID ruleId) {
        return recordedBy(ruleId).stream().map(Occurrence::day).toList();
    }

    /** As the rule would be had it started on {@code startsOn} and been paused before {@code nextOn}. */
    private void movedBack(UUID ruleId, LocalDate startsOn, LocalDate nextOn) {
        jdbc.sql("UPDATE recurring_rules SET starts_on = :startsOn, next_on = :nextOn WHERE id = :id")
                .param("startsOn", startsOn)
                .param("nextOn", nextOn)
                .param("id", ruleId)
                .update();
    }

    /** What the daily job writes when an occurrence of the rule is refused. */
    private void pausedByTheApp(UUID ruleId, String code) {
        jdbc.sql("UPDATE recurring_rules SET paused_at = now(), paused_reason = :code WHERE id = :id")
                .param("code", code)
                .param("id", ruleId)
                .update();
    }

    private String rulesSnapshot() {
        return jdbc.sql("""
                        SELECT coalesce(string_agg(row_to_json(stored)::text, ',' ORDER BY id), '')
                        FROM recurring_rules stored WHERE user_id = :userId""").param("userId", ana).query(String.class).single();
    }

    private long rulesOf(UUID userId) {
        return jdbc.sql("SELECT count(*) FROM recurring_rules WHERE user_id = :userId")
                .param("userId", userId)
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
        UUID userId = jdbc.sql("INSERT INTO users (email, name) VALUES (:email, 'Recurring Test') RETURNING id")
                .param("email", "recurring-" + UUID.randomUUID() + "@example.com")
                .query(UUID.class)
                .single();
        transactions.executeWithoutResult(status -> events.publishEvent(new UserSignedIn(userId)));
        return userId;
    }

    /** A checking account starts with 1,000.00 in it, the others with nothing. */
    private UUID createAccount(UUID userId, String name, String type) {
        String openingBalance =
                type.equals("CHECKING") ? ", \"openingBalance\": {\"amountMinor\": 100000, \"currency\": \"EUR\"}" : "";
        MvcTestResult created = post(userId, "/v1/accounts", newKey(), """
                {"name": "%s", "type": "%s", "currency": "EUR"%s}""".formatted(name, type, openingBalance));
        assertThat(created).hasStatus(HttpStatus.CREATED);
        return idOf(created);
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

    private void archive(String uri) {
        assertThat(mvc.patch()
                        .uri(uri)
                        .with(user(ana.toString()))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"archived\": true}"))
                .hasStatusOk();
    }

    private static String expense(
            UUID categoryId, UUID accountId, long minor, String frequency, LocalDate startsOn, String description) {
        return """
                {"type": "EXPENSE", "amount": {"amountMinor": %d, "currency": "EUR"}, "description": "%s",
                 "categoryId": "%s", "accountId": "%s", "frequency": "%s", "startsOn": "%s"}""".formatted(minor, description, categoryId, accountId, frequency, startsOn);
    }

    /** 200.00 a month. */
    private static String transfer(UUID fromAccountId, UUID toAccountId, LocalDate startsOn, String description) {
        return """
                {"type": "TRANSFER", "amount": {"amountMinor": 20000, "currency": "EUR"}, "description": "%s",
                 "fromAccountId": "%s", "toAccountId": "%s", "frequency": "MONTHLY", "startsOn": "%s"}""".formatted(description, fromAccountId, toAccountId, startsOn);
    }

    private MvcTestResult create(UUID userId, @Nullable String idempotencyKey, String body) {
        return post(userId, RULES, idempotencyKey, body);
    }

    private MvcTestResult patch(UUID userId, UUID ruleId, @Nullable String idempotencyKey, String body) {
        var request = mvc.patch()
                .uri(RULES + "/" + ruleId)
                .with(user(userId.toString()))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        return request.exchange();
    }

    private MvcTestResult get(UUID userId, UUID ruleId) {
        return mvc.get().uri(RULES + "/" + ruleId).with(user(userId.toString())).exchange();
    }

    private MvcTestResult list(UUID userId) {
        return mvc.get().uri(RULES).with(user(userId.toString())).exchange();
    }

    private MvcTestResult getTransaction(UUID userId, UUID transactionId) {
        return mvc.get()
                .uri("/v1/transactions/" + transactionId)
                .with(user(userId.toString()))
                .exchange();
    }

    private MvcTestResult post(UUID userId, String uri, @Nullable String idempotencyKey, String body) {
        var request = mvc.post()
                .uri(uri)
                .with(user(userId.toString()))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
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

    private static UUID idOf(MvcTestResult result) {
        return UUID.fromString(JsonPath.read(bodyOf(result), "$.id"));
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
