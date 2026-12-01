package io.github.muzachio.moneytrail.reports.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.jayway.jsonpath.JsonPath;
import io.github.muzachio.moneytrail.PostgresIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * A group's spending report, {@code GET /v1/groups/{id}/spending} (#133, ADR-0017): its expenses by
 * category or by month, and the signed-in member's share. Members join through an invite, as the app
 * does it.
 */
@AutoConfigureMockMvc
class GroupSpendingApiTests extends PostgresIntegrationTest {

    private static final LocalDate OCTOBER_10 = LocalDate.of(2026, 10, 10);
    private static final LocalDate NOVEMBER_3 = LocalDate.of(2026, 11, 3);
    private static final LocalDate NOVEMBER_20 = LocalDate.of(2026, 11, 20);

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private JdbcClient jdbc;

    private UUID ana;
    private UUID joao;
    private UUID group;

    @BeforeEach
    void coupleWithAGroup() {
        ana = newUser("Ana");
        joao = newUser("João");
        group = groupOf(ana);
        join(joao, inviteTo(group, ana));
    }

    @Test
    void sumsTheMonthByCategoryWithMyShare() {
        // Rent 900.00, half each; groceries 60.00 paid by João, split 2:1 for Ana; dinner in October.
        expense(ana, 90000, "rent", NOVEMBER_3, ana, split(ana, 1), split(joao, 1));
        expense(joao, 6000, "groceries", NOVEMBER_20, joao, split(ana, 2), split(joao, 1));
        expense(ana, 4000, "food", OCTOBER_10, ana, split(ana, 1), split(joao, 1));

        var body = assertThat(spending(ana, "category", "2026-11"))
                .hasStatus(HttpStatus.OK)
                .bodyJson();
        body.extractingPath("$.spending.amountMinor").isEqualTo(96000);
        body.extractingPath("$.spending.currency").isEqualTo("EUR");
        body.extractingPath("$.myShare.amountMinor").isEqualTo(49000);
        body.extractingPath("$.categories[0].category").isEqualTo("rent");
        body.extractingPath("$.categories[0].spending.amountMinor").isEqualTo(90000);
        body.extractingPath("$.categories[0].myShare.amountMinor").isEqualTo(45000);
        body.extractingPath("$.categories[1].category").isEqualTo("groceries");
        body.extractingPath("$.categories[1].myShare.amountMinor").isEqualTo(4000);
        body.extractingPath("$.categories.length()").isEqualTo(2);
        body.extractingPath("$.months").isNull();

        var joaoView = assertThat(spending(joao, "category", "2026-11")).bodyJson();
        joaoView.extractingPath("$.myShare.amountMinor").isEqualTo(47000);
    }

    @Test
    void sinceTheGroupBeganCoversEveryMonth() {
        expense(ana, 2000, "food", LocalDate.of(2026, 8, 5), joao, split(joao, 1));
        expense(ana, 4000, "food", OCTOBER_10, ana, split(ana, 1), split(joao, 1));
        expense(ana, 90000, "rent", NOVEMBER_3, ana, split(ana, 1), split(joao, 1));

        var byCategory = assertThat(spending(ana, "category", null)).bodyJson();
        byCategory.extractingPath("$.spending.amountMinor").isEqualTo(96000);
        byCategory.extractingPath("$.categories[1].category").isEqualTo("food");
        byCategory.extractingPath("$.categories[1].spending.amountMinor").isEqualTo(6000);
        byCategory.extractingPath("$.categories[1].myShare.amountMinor").isEqualTo(2000);

        // From the first month to the last one with an expense, September at zero.
        var byMonth = assertThat(spending(ana, "month", null)).bodyJson();
        byMonth.extractingPath("$.months[*].month").isEqualTo(List.of("2026-08", "2026-09", "2026-10", "2026-11"));
        byMonth.extractingPath("$.months[*].spending.amountMinor").isEqualTo(List.of(2000, 0, 4000, 90000));
        byMonth.extractingPath("$.months[*].myShare.amountMinor").isEqualTo(List.of(0, 0, 2000, 45000));
        byMonth.extractingPath("$.categories").isNull();

        var oneMonth = assertThat(spending(ana, "month", "2026-09")).bodyJson();
        oneMonth.extractingPath("$.months[*].month").isEqualTo(List.of("2026-09"));
        oneMonth.extractingPath("$.spending.amountMinor").isEqualTo(0);
    }

    @Test
    void paymentsAddNothing() {
        expense(ana, 90000, "rent", NOVEMBER_3, ana, split(ana, 1), split(joao, 1));
        settle(joao, 45000, joao, ana);

        var body = assertThat(spending(ana, "category", "2026-11")).bodyJson();
        body.extractingPath("$.spending.amountMinor").isEqualTo(90000);
        body.extractingPath("$.categories.length()").isEqualTo(1);
    }

    @Test
    void aReversedExpenseAddsNothingAndAnEditedOneOnlyItsCorrection() {
        UUID dinner = expense(ana, 4000, "food", NOVEMBER_3, ana, split(ana, 1), split(joao, 1));
        UUID taxi = expense(ana, 1500, "transport", NOVEMBER_3, ana, split(ana, 1), split(joao, 1));

        assertThat(reverse(ana, taxi, null)).hasStatus2xxSuccessful();
        // The dinner was 50.00 and leisure, Ana's treat: all of it hers.
        assertThat(reverse(joao, dinner, expenseBody(5000, "leisure", NOVEMBER_3, ana, split(ana, 1))))
                .hasStatus2xxSuccessful();

        var body = assertThat(spending(ana, "category", "2026-11")).bodyJson();
        body.extractingPath("$.spending.amountMinor").isEqualTo(5000);
        body.extractingPath("$.myShare.amountMinor").isEqualTo(5000);
        body.extractingPath("$.categories[*].category").isEqualTo(List.of("leisure"));
        assertThat(spending(joao, "category", "2026-11"))
                .bodyJson()
                .extractingPath("$.myShare.amountMinor")
                .isEqualTo(0);
    }

    @Test
    void aGroupsOwnCategoryShowsWithItsNameNow() {
        UUID culture = createCategory(ana, "Museums", "ticket");
        expense(ana, 2400, null, NOVEMBER_3, ana, culture, List.of(split(ana, 1), split(joao, 1)));
        expense(ana, 1000, "food", NOVEMBER_3, ana, null, List.of(split(ana, 1), split(joao, 1)));
        assertThat(mvc.patch()
                        .uri("/v1/groups/" + group + "/categories/" + culture)
                        .with(user(ana.toString()))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\": \"Culture\"}"))
                .hasStatus2xxSuccessful();

        var body = assertThat(spending(joao, "category", "2026-11")).bodyJson();
        body.extractingPath("$.categories[0].groupCategory.id").isEqualTo(culture.toString());
        body.extractingPath("$.categories[0].groupCategory.name").isEqualTo("Culture");
        body.extractingPath("$.categories[0].groupCategory.icon").isEqualTo("ticket");
        body.extractingPath("$.categories[0].category").isNull();
        body.extractingPath("$.categories[0].spending.amountMinor").isEqualTo(2400);
        body.extractingPath("$.categories[1].category").isEqualTo("food");
    }

    @Test
    void aGroupWithNoExpensesHasZeros() {
        var body = assertThat(spending(ana, "category", null)).bodyJson();
        body.extractingPath("$.spending.amountMinor").isEqualTo(0);
        body.extractingPath("$.myShare.amountMinor").isEqualTo(0);
        body.extractingPath("$.categories").asArray().isEmpty();
        assertThat(spending(ana, "month", null))
                .bodyJson()
                .extractingPath("$.months")
                .asArray()
                .isEmpty();
    }

    @Test
    void onlyMembersNowGetIt() {
        UUID rita = newUser("Rita");
        expense(ana, 90000, "rent", NOVEMBER_3, ana, split(ana, 1), split(joao, 1));
        assertProblem(spending(rita, "category", null), HttpStatus.NOT_FOUND, "group_not_found");

        // João settles up, leaves, and is a stranger from then on.
        settle(joao, 45000, joao, ana);
        assertThat(mvc.post()
                        .uri("/v1/groups/" + group + "/leave")
                        .with(user(joao.toString()))
                        .with(csrf()))
                .hasStatus2xxSuccessful();
        assertProblem(spending(joao, "category", null), HttpStatus.NOT_FOUND, "group_not_found");
    }

    @Test
    void refusesABadQuery() {
        assertProblem(spending(ana, "week", null), HttpStatus.BAD_REQUEST, "bad_request");
        assertProblem(spending(ana, "category", "2026-13"), HttpStatus.BAD_REQUEST, "bad_request");
        assertProblem(
                mvc.get()
                        .uri("/v1/groups/" + group + "/spending")
                        .with(user(ana.toString()))
                        .exchange(),
                HttpStatus.BAD_REQUEST,
                "bad_request");
    }

    private MvcTestResult spending(UUID userId, String groupBy, @Nullable String month) {
        String query = "groupBy=" + groupBy + (month == null ? "" : "&month=" + month);
        return mvc.get()
                .uri("/v1/groups/" + group + "/spending?" + query)
                .with(user(userId.toString()))
                .exchange();
    }

    private UUID expense(UUID by, long amountMinor, String category, LocalDate day, UUID paidBy, String... split) {
        return expense(by, amountMinor, category, day, paidBy, null, List.of(split));
    }

    private UUID expense(
            UUID by,
            long amountMinor,
            @Nullable String category,
            LocalDate day,
            UUID paidBy,
            @Nullable UUID groupCategory,
            List<String> split) {
        MvcTestResult recorded = mvc.post()
                .uri("/v1/groups/" + group + "/expenses")
                .with(user(by.toString()))
                .with(csrf())
                .header("Idempotency-Key", newKey())
                .contentType(MediaType.APPLICATION_JSON)
                .content(expenseBody(amountMinor, category, groupCategory, day, paidBy, split))
                .exchange();
        assertThat(recorded).hasStatus(HttpStatus.CREATED);
        return idOf(recorded);
    }

    private static String expenseBody(long amountMinor, String category, LocalDate day, UUID paidBy, String... split) {
        return "{\"replacement\": " + expenseBody(amountMinor, category, null, day, paidBy, List.of(split)) + "}";
    }

    private static String expenseBody(
            long amountMinor,
            @Nullable String category,
            @Nullable UUID groupCategory,
            LocalDate day,
            UUID paidBy,
            List<String> split) {
        String which = category != null
                ? "\"category\": \"%s\"".formatted(category)
                : "\"groupCategoryId\": \"%s\"".formatted(groupCategory);
        return """
                {"amount": {"amountMinor": %d, "currency": "EUR"}, "occurredOn": "%s", "description": "Expense", %s,
                 "paidBy": "%s", "split": {"method": "SHARES", "members": [%s]}}""".formatted(amountMinor, day, which, paidBy, String.join(", ", new ArrayList<>(split)));
    }

    private static String split(UUID member, int shares) {
        return "{\"userId\": \"%s\", \"value\": %d}".formatted(member, shares);
    }

    private MvcTestResult reverse(UUID by, UUID expense, @Nullable String body) {
        var request = mvc.post()
                .uri("/v1/groups/" + group + "/expenses/" + expense + "/reverse")
                .with(user(by.toString()))
                .with(csrf())
                .header("Idempotency-Key", newKey());
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return request.exchange();
    }

    private void settle(UUID by, long amountMinor, UUID from, UUID to) {
        assertThat(mvc.post()
                        .uri("/v1/groups/" + group + "/settlements")
                        .with(user(by.toString()))
                        .with(csrf())
                        .header("Idempotency-Key", newKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"amount": {"amountMinor": %d, "currency": "EUR"}, "occurredOn": "%s", "from": "%s", "to": "%s"}""".formatted(amountMinor, NOVEMBER_20, from, to)))
                .hasStatus(HttpStatus.CREATED);
    }

    private UUID createCategory(UUID by, String name, String icon) {
        MvcTestResult created = mvc.post()
                .uri("/v1/groups/" + group + "/categories")
                .with(user(by.toString()))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"%s\", \"icon\": \"%s\"}".formatted(name, icon))
                .exchange();
        assertThat(created).hasStatus(HttpStatus.CREATED);
        return idOf(created);
    }

    private UUID newUser(String name) {
        return jdbc.sql("INSERT INTO users (email, name) VALUES (:email, :name) RETURNING id")
                .param("email", "group-spending-" + UUID.randomUUID() + "@example.com")
                .param("name", name)
                .query(UUID.class)
                .single();
    }

    private UUID groupOf(UUID userId) {
        MvcTestResult created = mvc.post()
                .uri("/v1/groups")
                .with(user(userId.toString()))
                .with(csrf())
                .header("Idempotency-Key", newKey())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"Home\"}")
                .exchange();
        assertThat(created).hasStatus(HttpStatus.CREATED);
        return idOf(created);
    }

    private String inviteTo(UUID groupId, UUID by) {
        MvcTestResult invite = mvc.post()
                .uri("/v1/groups/" + groupId + "/invites")
                .with(user(by.toString()))
                .with(csrf())
                .exchange();
        assertThat(invite).hasStatus(HttpStatus.CREATED);
        return JsonPath.read(body(invite), "$.token");
    }

    private void join(UUID userId, String token) {
        assertThat(mvc.post()
                        .uri("/v1/invites/accept")
                        .with(user(userId.toString()))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\": \"%s\"}".formatted(token)))
                .hasStatus2xxSuccessful();
    }

    private static UUID idOf(MvcTestResult result) {
        String id = JsonPath.read(body(result), "$.id");
        return UUID.fromString(id);
    }

    private static String body(MvcTestResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    private static String newKey() {
        return UUID.randomUUID().toString();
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
