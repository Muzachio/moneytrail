package io.github.muzachio.moneytrail.budgets.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.jayway.jsonpath.JsonPath;
import io.github.muzachio.moneytrail.PostgresIntegrationTest;
import io.github.muzachio.moneytrail.identity.UserSignedIn;
import io.github.muzachio.moneytrail.notifications.Notification;
import io.github.muzachio.moneytrail.personal.PersonalLedgerQueries;
import io.github.muzachio.moneytrail.reports.SpendingQueries;
import io.github.muzachio.moneytrail.shared.Money;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * GET /v1/budgets and PUT and DELETE /v1/budgets/{categoryId} (ADR-0020), and the alerts of real
 * transactions, recorded through the API as the app records them. A budget set through the API starts
 * in the current month, so the ones of earlier months are set through {@link Budgets}, as the API
 * would have then. Every amount is invented.
 */
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class BudgetsApiTests extends PostgresIntegrationTest {

    private static final String BUDGETS = "/v1/budgets";
    private static final Currency EUR = Currency.getInstance("EUR");
    private static final YearMonth THIS_MONTH = Budgets.currentMonth();
    /** The device of RFC 8291's example, so nobody's. */
    private static final String P256_KEY =
            "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4";

    private static final String SENT = "Sent a notification, to this log only";

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private Budgets budgets;

    @Autowired
    private BudgetStore store;

    @Autowired
    private SpendingQueries spending;

    @Autowired
    private PersonalLedgerQueries personalLedgers;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcClient jdbc;

    private UUID ana;
    private UUID checking;
    private UUID food;
    private UUID leisure;
    private UUID salary;

    @BeforeEach
    void signInAna() {
        ana = signedInUser("Ana");
        checking = createAccount(ana);
        food = categoryOf(ana, "food");
        leisure = categoryOf(ana, "leisure");
        salary = categoryOf(ana, "salary");
    }

    @Test
    void aBudgetSetIsListedWithWhatWasSpentAndWhatIsLeft() {
        record(ana, food, 8250, "Groceries", THIS_MONTH.atDay(1));
        record(ana, leisure, 1500, "Cinema", THIS_MONTH.atDay(1));

        MvcTestResult set = set(ana, food, 30000);

        Map<String, Object> budget = budget(food, "food", "utensils", 30000, 8250);
        assertThat(set).hasStatusOk().bodyJson().isStrictlyEqualTo(json(budget));
        assertThat(list(ana, null))
                .hasStatusOk()
                .bodyJson()
                .isStrictlyEqualTo(json(Map.of("month", THIS_MONTH.toString(), "items", List.of(budget))));
        assertThat(list(ana, THIS_MONTH)).bodyJson().isStrictlyEqualTo(text(list(ana, null)));
    }

    @Test
    void listsInTheOrderTheCategoriesWereCreatedAndGoesBelowZero() {
        UUID pilates = createCategory(ana, "Pilates classes");
        set(ana, pilates, 4000);
        set(ana, leisure, 1000);
        set(ana, food, 30000);
        record(ana, leisure, 1500, "Cinema", THIS_MONTH.atDay(1));

        List<Map<String, Object>> items = items(list(ana, null));

        assertThat(items)
                .extracting(item -> item.get("categoryId"))
                .containsExactly(food.toString(), leisure.toString(), pilates.toString());
        assertThat(items.get(1)).containsEntry("left", money(-500));
        assertThat(items.get(2))
                .containsEntry("name", "Pilates classes")
                .containsEntry("spent", money(0))
                .doesNotContainKey("key");
    }

    @Test
    void aSecondChangeInTheSameMonthReplacesTheFirst() {
        set(ana, food, 30000);
        set(ana, food, 25000);

        assertThat(limitsIn(THIS_MONTH)).containsExactly(Map.entry(food, 25000L));
        assertThat(rows()).isEqualTo(1);
    }

    @Test
    void changingOrRemovingABudgetLeavesEarlierMonthsAsTheyWere() {
        setSince(THIS_MONTH.minusMonths(3), food, 20000);
        setSince(THIS_MONTH.minusMonths(1), food, 25000);
        setSince(THIS_MONTH.minusMonths(1), leisure, 5000);
        record(ana, food, 12000, "Groceries", THIS_MONTH.minusMonths(3).atEndOfMonth());

        set(ana, food, 40000);
        assertThat(remove(ana, leisure)).hasStatus(HttpStatus.NO_CONTENT);

        assertThat(limitsIn(THIS_MONTH.minusMonths(4))).isEmpty();
        assertThat(limitsIn(THIS_MONTH.minusMonths(3))).containsExactly(Map.entry(food, 20000L));
        assertThat(limitsIn(THIS_MONTH.minusMonths(2))).containsExactly(Map.entry(food, 20000L));
        assertThat(limitsIn(THIS_MONTH.minusMonths(1)))
                .containsExactly(Map.entry(food, 25000L), Map.entry(leisure, 5000L));
        assertThat(limitsIn(THIS_MONTH)).containsExactly(Map.entry(food, 40000L));
        assertThat(limitsIn(THIS_MONTH.plusMonths(1)))
                .as("until it changes again")
                .containsExactly(Map.entry(food, 40000L));
        assertThat(items(list(ana, THIS_MONTH.minusMonths(3))))
                .singleElement()
                .isEqualTo(budget(food, "food", "utensils", 20000, 12000));
    }

    @Test
    void removingABudgetCanBeRepeatedAndUndoneInTheSameMonth() {
        set(ana, food, 30000);

        assertThat(remove(ana, food)).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(remove(ana, food)).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(remove(ana, leisure)).as("never had one").hasStatus(HttpStatus.NO_CONTENT);
        assertThat(items(list(ana, null))).isEmpty();
        assertThat(rows()).as("nothing written for leisure").isEqualTo(1);

        set(ana, food, 28000);
        assertThat(limitsIn(THIS_MONTH)).containsExactly(Map.entry(food, 28000L));
    }

    @Test
    void anArchivedCategoryKeepsItsBudgetUntilItIsRemovedButGetsNoNewLimit() {
        set(ana, food, 30000);
        archive(ana, food);

        assertThat(limitsIn(THIS_MONTH)).containsExactly(Map.entry(food, 30000L));
        assertProblem(set(ana, food, 40000), HttpStatus.UNPROCESSABLE_CONTENT, "category_archived");
        assertThat(remove(ana, food)).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(limitsIn(THIS_MONTH)).isEmpty();
    }

    @Test
    void refusesALimitThatCannotBeAndWritesNothing() {
        assertProblem(set(ana, salary, 30000), HttpStatus.UNPROCESSABLE_CONTENT, "category_kind_mismatch");
        assertProblem(set(ana, checking, 30000), HttpStatus.NOT_FOUND, "category_not_found");
        assertProblem(remove(ana, checking), HttpStatus.NOT_FOUND, "category_not_found");
        assertProblem(setTo(ana, food, "30000", "USD"), HttpStatus.UNPROCESSABLE_CONTENT, "currency_mismatch");
        assertProblem(setTo(ana, food, "30000", "ABC"), HttpStatus.UNPROCESSABLE_CONTENT, "currency_mismatch");
        for (String amount : List.of("0", "-1", "12.5", "9007199254740992", "null")) {
            assertProblem(setTo(ana, food, amount, "EUR"), HttpStatus.BAD_REQUEST, "bad_request");
        }
        assertProblem(send(HttpMethod.PUT, ana, BUDGETS + "/" + food, "{}"), HttpStatus.BAD_REQUEST, "bad_request");
        assertThat(rows()).isZero();
    }

    @Test
    void refusesAMalformedMonthAndARequestWithoutASession() {
        for (String month : List.of("2026-13", "2026-1", "December")) {
            assertProblem(
                    send(HttpMethod.GET, ana, BUDGETS + "?month=" + month, null),
                    HttpStatus.BAD_REQUEST,
                    "bad_request");
        }
        assertThat(mvc.get().uri(BUDGETS)).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(mvc.delete().uri(BUDGETS + "/" + food).with(csrf())).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    /** A session from before #42 may belong to a user who has no ledger yet. */
    @Test
    void aUserWithoutALedgerHasNoBudgets() {
        UUID newcomer = newUser("Newcomer");

        assertThat(items(list(newcomer, null))).isEmpty();
        assertProblem(set(newcomer, food, 100), HttpStatus.NOT_FOUND, "category_not_found");
        assertProblem(remove(newcomer, food), HttpStatus.NOT_FOUND, "category_not_found");
    }

    /**
     * What a budget took is the spending report's figure for the same month: an edit counts once, a
     * reversal not at all, the days next to the month neither, and a group's expense only by Ana's
     * share, which reaches a threshold as any expense does.
     */
    @Test
    void whatWasSpentIsTheReportsFigureWithTheSharesOfGroups() {
        set(ana, food, 10000);
        UUID joao = signedInUser("João");
        UUID group = groupOf(ana, joao);
        mirror(ana, group);

        record(ana, food, 700, "Bakery", THIS_MONTH.atDay(1));
        record(ana, food, 60, "Water", THIS_MONTH.atEndOfMonth());
        record(ana, food, 9999, "Last month", THIS_MONTH.minusMonths(1).atEndOfMonth());
        record(ana, food, 9999, "Next month", THIS_MONTH.plusMonths(1).atDay(1));
        reverse(ana, record(ana, food, 9000, "A mistake", THIS_MONTH.atDay(1)), null);
        reverse(
                ana,
                record(ana, food, 5000, "Lunch", THIS_MONTH.atDay(1)),
                expense(food, 500, "Lunch", THIS_MONTH.atDay(1)));
        awaitListeners();
        long own = 700 + 60 + 500;
        assertThat(items(list(ana, null)))
                .singleElement()
                .satisfies(item -> assertThat(item).containsEntry("spent", money(own)));

        // Ana's half of 160.00, with João paying.
        groupExpense(joao, group, 16000, ana, joao);
        awaitListeners();
        awaitListeners();

        assertThat(items(list(ana, null)))
                .singleElement()
                .isEqualTo(budget(food, "food", "utensils", 10000, own + 8000));
        assertThat(reportedFor(food)).isEqualTo(own + 8000);
        assertThat(spending.spendingByCategory(ana, THIS_MONTH))
                .containsExactly(Map.entry(food, new Money(own + 8000, EUR)));
        assertThat(alerts(ana)).contains(80);
    }

    @Test
    void anExpenseOfAPastMonthNeverAlerts() {
        setSince(THIS_MONTH.minusMonths(1), food, 10000);

        record(ana, food, 10000, "Late", THIS_MONTH.minusMonths(1).atEndOfMonth());
        awaitListeners();
        assertThat(alerts(ana)).isEmpty();

        record(ana, food, 8000, "Groceries", THIS_MONTH.atDay(1));
        awaitListeners();
        assertThat(alerts(ana)).containsExactly(80);
    }

    /** ADR-0022: with no device on, the alert is still written, so one turned on later gets no old one. */
    @Test
    void aDeviceTurnedOnLaterGetsNoOldAlertButTheNextOne(CapturedOutput output) {
        set(ana, food, 10000);
        record(ana, food, 8000, "Groceries", THIS_MONTH.atDay(1));
        awaitListeners();
        assertThat(alerts(ana)).containsExactly(80);

        turnNotificationsOn(ana);
        record(ana, food, 500, "Bakery", THIS_MONTH.atDay(1));
        awaitListeners();
        assertThat(output).doesNotContain(SENT);

        record(ana, food, 1500, "Dinner", THIS_MONTH.atDay(1));
        awaitListeners();
        assertThat(alerts(ana)).containsExactly(80, 100);
        assertThat(output).containsOnlyOnce(SENT);
    }

    /** A known name in each language, one the person typed as it is. */
    @Test
    void theAlertNamesTheCategoryInBothLanguages() {
        UUID pilates = createCategory(ana, "Pilates classes");
        setSince(YearMonth.of(2026, 3), food, 100);
        setSince(YearMonth.of(2026, 3), pilates, 100);
        record(ana, food, 100, "Groceries", LocalDate.of(2026, 3, 1));
        record(ana, pilates, 90, "Class", LocalDate.of(2026, 3, 1));
        List<Notification> sent = new ArrayList<>();
        BudgetAlerts alerts = new BudgetAlerts(store, spending, personalLedgers, (userId, alert) -> sent.add(alert));

        alerts.spendingChanged(ana, food, YearMonth.of(2026, 3));
        alerts.spendingChanged(ana, pilates, YearMonth.of(2026, 3));

        assertThat(sent)
                .containsExactly(
                        new Notification(
                                "budget/" + food + "/2026-03/100",
                                "/budgets",
                                new Notification.Text("Food", "Reached 100% of its budget for March."),
                                new Notification.Text("Alimentação", "Chegou a 100% do orçamento de março.")),
                        new Notification(
                                "budget/" + pilates + "/2026-03/80",
                                "/budgets",
                                new Notification.Text("Pilates classes", "Reached 80% of its budget for March."),
                                new Notification.Text("Pilates classes", "Chegou a 80% do orçamento de março.")));
    }

    private void setSince(YearMonth month, UUID categoryId, long minor) {
        budgets.setFrom(month, ana, categoryId, new Money(minor, EUR));
    }

    private MvcTestResult set(UUID userId, UUID categoryId, long minor) {
        return setTo(userId, categoryId, Long.toString(minor), "EUR");
    }

    private MvcTestResult setTo(UUID userId, UUID categoryId, String amount, String currency) {
        return send(HttpMethod.PUT, userId, BUDGETS + "/" + categoryId, """
                {"limit": {"amountMinor": %s, "currency": "%s"}}""".formatted(amount, currency));
    }

    private MvcTestResult remove(UUID userId, UUID categoryId) {
        return send(HttpMethod.DELETE, userId, BUDGETS + "/" + categoryId, null);
    }

    private MvcTestResult list(UUID userId, @Nullable YearMonth month) {
        return send(HttpMethod.GET, userId, BUDGETS + (month == null ? "" : "?month=" + month), null);
    }

    /** Ana's budgets of a month, through the API: the limit of each category, in the order listed. */
    private Map<UUID, Long> limitsIn(YearMonth month) {
        Map<UUID, Long> limits = new LinkedHashMap<>();
        for (Map<String, Object> item : items(list(ana, month))) {
            limits.put(
                    UUID.fromString((String) item.get("categoryId")),
                    ((Number) JsonPath.read(item, "$.limit.amountMinor")).longValue());
        }
        return limits;
    }

    private long rows() {
        return jdbc.sql("SELECT count(*) FROM budgets WHERE user_id = :userId")
                .param("userId", ana)
                .query(Long.class)
                .single();
    }

    private List<Integer> alerts(UUID userId) {
        return jdbc.sql("SELECT threshold FROM budget_alerts WHERE user_id = :userId ORDER BY month, threshold")
                .param("userId", userId)
                .query((row, rowNumber) -> row.getInt("threshold"))
                .list();
    }

    /** Every delivered publication is deleted (ADR-0014), so an empty table means every listener ran. */
    private void awaitListeners() {
        await().atMost(Duration.ofSeconds(10))
                .until(() -> jdbc.sql("SELECT count(*) = 0 FROM event_publication")
                        .query(Boolean.class)
                        .single());
    }

    private long reportedFor(UUID categoryId) {
        MvcTestResult report = send(
                HttpMethod.GET,
                ana,
                "/v1/reports/spending?groupBy=category&from=" + THIS_MONTH.atDay(1) + "&to="
                        + THIS_MONTH.atEndOfMonth(),
                null);
        List<Number> found = JsonPath.read(
                text(report), "$.categories[?(@.categoryId == '" + categoryId + "')].spending.amountMinor");
        return found.getFirst().longValue();
    }

    private UUID record(UUID userId, UUID categoryId, long minor, String description, LocalDate day) {
        return idOf(send(HttpMethod.POST, userId, "/v1/transactions", expense(categoryId, minor, description, day)));
    }

    private String expense(UUID categoryId, long minor, String description, LocalDate day) {
        return """
                {"type": "EXPENSE", "categoryId": "%s", "accountId": "%s",
                 "amount": {"amountMinor": %d, "currency": "EUR"}, "description": "%s", "occurredOn": "%s"}""".formatted(categoryId, checking, minor, description, day);
    }

    private void reverse(UUID userId, UUID transactionId, @Nullable String replacement) {
        assertThat(send(
                        HttpMethod.POST,
                        userId,
                        "/v1/transactions/" + transactionId + "/reverse",
                        replacement == null ? "{}" : "{\"replacement\": " + replacement + "}"))
                .hasStatus2xxSuccessful();
    }

    private UUID groupOf(UUID owner, UUID member) {
        UUID group = idOf(send(HttpMethod.POST, owner, "/v1/groups", "{\"name\": \"Porto weekend\"}"));
        MvcTestResult link = send(HttpMethod.POST, owner, "/v1/groups/" + group + "/invites", null);
        assertThat(send(HttpMethod.POST, member, "/v1/invites/accept", """
                {"token": "%s"}""".formatted(
                                JsonPath.<String>read(text(link), "$.token"))))
                .hasStatusOk();
        return group;
    }

    private void mirror(UUID userId, UUID group) {
        assertThat(send(HttpMethod.PUT, userId, "/v1/groups/" + group + "/mirror", """
                {"categoryId": "%s", "accountId": "%s"}""".formatted(leisure, checking)))
                .hasStatusOk();
    }

    private void groupExpense(UUID paidBy, UUID group, long minor, UUID one, UUID other) {
        assertThat(send(HttpMethod.POST, paidBy, "/v1/groups/" + group + "/expenses", """
                {"amount": {"amountMinor": %d, "currency": "EUR"}, "occurredOn": "%s", "description": "Dinner",
                 "category": "food", "paidBy": "%s",
                 "split": {"method": "EQUALLY", "members": [{"userId": "%s"}, {"userId": "%s"}]}}""".formatted(
                                minor, THIS_MONTH.atDay(1), paidBy, one, other)))
                .hasStatus(HttpStatus.CREATED);
    }

    /** Any keys of the right length do: the sender of the tests only logs (LoggingPushSender). */
    private void turnNotificationsOn(UUID userId) {
        assertThat(send(HttpMethod.POST, userId, "/v1/notifications/devices", """
                {"endpoint": "https://fcm.googleapis.com/fcm/send/%s", "language": "pt-PT",
                 "keys": {"p256dh": "%s", "auth": "%s"}}""".formatted(
                                UUID.randomUUID(), P256_KEY, "A".repeat(22))))
                .hasStatusOk();
    }

    private UUID createAccount(UUID userId) {
        return idOf(send(
                HttpMethod.POST,
                userId,
                "/v1/accounts",
                "{\"name\": \"Everyday checking\", \"type\": \"CHECKING\", \"currency\": \"EUR\"}"));
    }

    private UUID createCategory(UUID userId, String name) {
        return idOf(send(
                HttpMethod.POST,
                userId,
                "/v1/categories",
                "{\"kind\": \"EXPENSE\", \"name\": \"%s\"}".formatted(name)));
    }

    private void archive(UUID userId, UUID categoryId) {
        assertThat(send(HttpMethod.PATCH, userId, "/v1/categories/" + categoryId, "{\"archived\": true}"))
                .hasStatusOk();
    }

    private UUID categoryOf(UUID userId, String key) {
        List<String> found = JsonPath.read(
                text(send(HttpMethod.GET, userId, "/v1/categories", null)), "$.items[?(@.key == '" + key + "')].id");
        return UUID.fromString(found.getFirst());
    }

    private UUID signedInUser(String name) {
        UUID userId = newUser(name);
        transactions.executeWithoutResult(status -> events.publishEvent(new UserSignedIn(userId)));
        return userId;
    }

    private UUID newUser(String name) {
        return jdbc.sql("INSERT INTO users (email, name) VALUES (:email, :name) RETURNING id")
                .param("email", "budgets-" + UUID.randomUUID() + "@example.com")
                .param("name", name)
                .query(UUID.class)
                .single();
    }

    /** With an Idempotency-Key, which the endpoints that take none ignore. */
    private MvcTestResult send(HttpMethod method, UUID userId, String uri, @Nullable String body) {
        var request = mvc.method(method)
                .uri(uri)
                .with(user(userId.toString()))
                .with(csrf())
                .header("Idempotency-Key", UUID.randomUUID().toString());
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return request.exchange();
    }

    private static UUID idOf(MvcTestResult created) {
        assertThat(created).hasStatus(HttpStatus.CREATED);
        return UUID.fromString(JsonPath.read(text(created), "$.id"));
    }

    private static List<Map<String, Object>> items(MvcTestResult listed) {
        assertThat(listed).hasStatusOk();
        return JsonPath.read(text(listed), "$.items");
    }

    private static Map<String, Object> budget(UUID categoryId, String key, String icon, long limit, long spent) {
        return Map.of(
                "categoryId", categoryId.toString(),
                "key", key,
                "icon", icon,
                "limit", money(limit),
                "spent", money(spent),
                "left", money(limit - spent));
    }

    private static Map<String, Object> money(long minor) {
        return Map.of("amountMinor", (int) minor, "currency", "EUR");
    }

    private static String json(Map<String, Object> value) {
        return JsonPath.parse(value).jsonString();
    }

    private static String text(MvcTestResult result) {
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
