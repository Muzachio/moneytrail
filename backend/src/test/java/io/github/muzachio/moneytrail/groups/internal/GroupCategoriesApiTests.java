package io.github.muzachio.moneytrail.groups.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.jayway.jsonpath.JsonPath;
import io.github.muzachio.moneytrail.PostgresIntegrationTest;
import io.github.muzachio.moneytrail.ledger.Account;
import io.github.muzachio.moneytrail.ledger.AccountKind;
import io.github.muzachio.moneytrail.ledger.Ledger;
import io.github.muzachio.moneytrail.ledger.LedgerOwner;
import io.github.muzachio.moneytrail.ledger.LedgerService;
import io.github.muzachio.moneytrail.ledger.NewAccount;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A group's own categories (#132, ADR-0016): the endpoints of api/openapi.yaml, their rules, and the
 * expenses that pick one. The categories the app knows are GroupExpensesApiTests'.
 */
@AutoConfigureMockMvc
class GroupCategoriesApiTests extends PostgresIntegrationTest {

    private static final Currency EUR = Currency.getInstance("EUR");
    private static final LocalDate DAY = LocalDate.of(2026, 11, 28);

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private LedgerService ledger;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate transactions;

    private UUID ana;
    private UUID joao;
    private UUID group;

    @BeforeEach
    void groupOfTwo() {
        ana = newUser("Ana");
        joao = newUser("João");
        group = groupOf(ana);
        addMember(group, joao);
    }

    @Test
    void anyMemberCreatesOneThatEveryMemberSees() {
        MvcTestResult created = create(joao, group, "{\"name\": \"  Culture \", \"icon\": \"ticket\"}");

        var body = assertThat(created).hasStatus(HttpStatus.CREATED).bodyJson();
        body.extractingPath("$.name").isEqualTo("Culture");
        body.extractingPath("$.icon").isEqualTo("ticket");
        body.extractingPath("$.archived").isEqualTo(false);
        UUID culture = idOf(created);

        MvcTestResult listed = list(ana, group);
        assertThat(listed).hasStatus(HttpStatus.OK);
        assertThat(JsonPath.<List<String>>read(body(listed), "$.items[*].id")).containsExactly(culture.toString());
    }

    @Test
    void takesTheTagWhenNoIconIsSentAndListsInTheOrderOfCreation() {
        UUID wedding = idOf(create(ana, group, "{\"name\": \"Wedding\"}"));
        UUID culture = idOf(create(ana, group, "{\"name\": \"Culture\"}"));

        MvcTestResult listed = list(ana, group);
        assertThat(JsonPath.<List<String>>read(body(listed), "$.items[*].id"))
                .containsExactly(wedding.toString(), culture.toString());
        assertThat(JsonPath.<List<String>>read(body(listed), "$.items[*].icon")).containsOnly("tag");
    }

    @Test
    void refusesANameTakenIgnoringCaseUntilTheOtherIsArchived() {
        UUID culture = idOf(create(ana, group, "{\"name\": \"Culture\"}"));

        assertProblem(create(joao, group, "{\"name\": \"CULTURE\"}"), HttpStatus.CONFLICT, "group_category_name_taken");

        assertThat(update(ana, group, culture, "{\"archived\": true}")).hasStatus(HttpStatus.OK);
        UUID again = idOf(create(joao, group, "{\"name\": \"culture\"}"));
        assertProblem(
                update(ana, group, culture, "{\"archived\": false}"), HttpStatus.CONFLICT, "group_category_name_taken");
        assertProblem(update(ana, group, again, "{\"name\": \"Culture\"}"), HttpStatus.OK, null);
    }

    /** Another group may use the same name: names are unique within a group. */
    @Test
    void anotherGroupMayHaveTheSameName() {
        create(ana, group, "{\"name\": \"Culture\"}");

        assertThat(create(ana, groupOf(ana), "{\"name\": \"Culture\"}")).hasStatus(HttpStatus.CREATED);
    }

    /** The app's names are compared in English, ignoring case: pick the known one instead. */
    @Test
    void refusesANameTheAppKnows() {
        assertProblem(
                create(ana, group, "{\"name\": \"Groceries\"}"), HttpStatus.CONFLICT, "group_category_name_known");
        assertProblem(
                create(ana, group, "{\"name\": \"phone AND internet\"}"),
                HttpStatus.CONFLICT,
                "group_category_name_known");
        // In Portuguese too, accents aside, whatever language the client shows.
        for (String name : List.of("Supermercado", "ALIMENTACAO", "cuidados   pessoais")) {
            assertProblem(
                    create(ana, group, "{\"name\": \"%s\"}".formatted(name)),
                    HttpStatus.CONFLICT,
                    "group_category_name_known");
        }
        UUID culture = idOf(create(ana, group, "{\"name\": \"Culture\"}"));
        assertProblem(
                update(ana, group, culture, "{\"name\": \"Travel\"}"),
                HttpStatus.CONFLICT,
                "group_category_name_known");
    }

    @Test
    void refusesABlankNameAnUnknownIconAndAnEmptyChange() {
        assertProblem(create(ana, group, "{\"name\": \"   \"}"), HttpStatus.BAD_REQUEST, "bad_request");
        assertProblem(create(ana, group, "{\"name\": \"\u00a0\u00a0\"}"), HttpStatus.BAD_REQUEST, "bad_request");
        assertProblem(
                create(ana, group, "{\"name\": \"Culture\", \"icon\": \"rocket\"}"),
                HttpStatus.BAD_REQUEST,
                "bad_request");
        UUID culture = idOf(create(ana, group, "{\"name\": \"Culture\"}"));
        assertProblem(update(ana, group, culture, "{}"), HttpStatus.BAD_REQUEST, "bad_request");
    }

    @Test
    void renamesChangesTheIconArchivesAndRestores() {
        UUID culture = idOf(create(ana, group, "{\"name\": \"Culture\"}"));

        var renamed = assertThat(update(joao, group, culture, "{\"name\": \"Museums\", \"icon\": \"landmark\"}"))
                .hasStatus(HttpStatus.OK)
                .bodyJson();
        renamed.extractingPath("$.name").isEqualTo("Museums");
        renamed.extractingPath("$.icon").isEqualTo("landmark");

        assertThat(update(joao, group, culture, "{\"archived\": true}"))
                .hasStatus(HttpStatus.OK)
                .bodyJson()
                .extractingPath("$.archived")
                .isEqualTo(true);
        assertThat(JsonPath.<List<Boolean>>read(body(list(ana, group)), "$.items[*].archived"))
                .containsExactly(true);
        assertThat(update(joao, group, culture, "{\"archived\": false}"))
                .hasStatus(HttpStatus.OK)
                .bodyJson()
                .extractingPath("$.archived")
                .isEqualTo(false);
    }

    /** Whether a category exists in another group is not revealed, nor whether a group does. */
    @Test
    void aCategoryOfAnotherGroupIsNotFoundAndOutsidersFindNoGroup() {
        UUID other = groupOf(ana);
        UUID theirs = idOf(create(ana, other, "{\"name\": \"Culture\"}"));

        assertProblem(
                update(ana, group, theirs, "{\"name\": \"Theatre\"}"),
                HttpStatus.NOT_FOUND,
                "group_category_not_found");
        UUID outsider = newUser("Rita");
        assertProblem(list(outsider, group), HttpStatus.NOT_FOUND, "group_not_found");
        assertProblem(create(outsider, group, "{\"name\": \"Culture\"}"), HttpStatus.NOT_FOUND, "group_not_found");
    }

    @Test
    void anArchivedGroupTakesNoNewCategoriesAndNoChanges() {
        UUID culture = idOf(create(ana, group, "{\"name\": \"Culture\"}"));
        archive(group);

        assertProblem(create(ana, group, "{\"name\": \"Wedding\"}"), HttpStatus.CONFLICT, "group_archived");
        assertProblem(update(ana, group, culture, "{\"name\": \"Theatre\"}"), HttpStatus.CONFLICT, "group_archived");
        assertThat(list(ana, group)).hasStatus(HttpStatus.OK);
    }

    @Test
    void anExpenseInTheGroupsOwnCategoryShowsItsNameAndIconNow() {
        UUID culture = idOf(create(ana, group, "{\"name\": \"Culture\", \"icon\": \"ticket\"}"));
        MvcTestResult recorded = record(ana, group, expenseIn("\"groupCategoryId\": \"%s\"".formatted(culture)));

        var body = assertThat(recorded).hasStatus(HttpStatus.CREATED).bodyJson();
        body.extractingPath("$.groupCategory.id").isEqualTo(culture.toString());
        body.extractingPath("$.groupCategory.name").isEqualTo("Culture");
        body.extractingPath("$.groupCategory.icon").isEqualTo("ticket");
        assertThat(JsonPath.<Map<String, Object>>read(body(recorded), "$")).doesNotContainKey("category");

        update(joao, group, culture, "{\"name\": \"Museums\", \"icon\": \"landmark\"}");
        MvcTestResult detail = get(joao, idOf(recorded));
        assertThat(JsonPath.<String>read(body(detail), "$.expense.groupCategory.name"))
                .isEqualTo("Museums");
        assertThat(JsonPath.<String>read(body(detail), "$.expense.groupCategory.icon"))
                .isEqualTo("landmark");
        assertThat(JsonPath.<String>read(body(detail), "$.trail[0].groupCategory.name"))
                .isEqualTo("Museums");
        assertThat(JsonPath.<String>read(body(listExpenses(joao)), "$.items[0].expense.groupCategory.name"))
                .isEqualTo("Museums");
    }

    /** An edit can move an expense between the app's categories and the group's own, and the trail shows it. */
    @Test
    void anEditChangesTheCategoryAndTheTrailShowsEachVersions() {
        UUID culture = idOf(create(ana, group, "{\"name\": \"Culture\"}"));
        UUID recorded = idOf(record(ana, group, expenseIn("\"category\": \"leisure\"")));

        MvcTestResult edited = reverse(
                joao,
                recorded,
                "{\"replacement\": " + expenseIn("\"groupCategoryId\": \"%s\"".formatted(culture)) + "}");

        assertThat(edited).hasStatus(HttpStatus.OK);
        String detail = body(edited);
        assertThat(JsonPath.<String>read(detail, "$.expense.groupCategory.id")).isEqualTo(culture.toString());
        assertThat(JsonPath.<List<String>>read(detail, "$.trail[*].category")).containsExactly("leisure", "leisure");
        assertThat(JsonPath.<List<String>>read(detail, "$.trail[*].groupCategory.name"))
                .containsExactly("Culture");
        assertThat(JsonPath.<List<String>>read(detail, "$.trail[*].action"))
                .containsExactly("RECORDED", "REVERSED", "CORRECTED");
    }

    @Test
    void refusesBothCategoriesOrNeither() {
        UUID culture = idOf(create(ana, group, "{\"name\": \"Culture\"}"));

        assertProblem(
                record(ana, group, expenseIn("\"category\": \"food\", \"groupCategoryId\": \"%s\"".formatted(culture))),
                HttpStatus.BAD_REQUEST,
                "bad_request");
        assertProblem(record(ana, group, expenseIn(null)), HttpStatus.BAD_REQUEST, "bad_request");
        assertThat(entriesInGroup(group)).isZero();
    }

    /** A body id that is not the group's answers like one that does not exist (CLAUDE.md, Testing). */
    @Test
    void refusesACategoryOfAnotherGroupOrAnArchivedOne() {
        UUID theirs = idOf(create(ana, groupOf(ana), "{\"name\": \"Culture\"}"));
        UUID wedding = idOf(create(ana, group, "{\"name\": \"Wedding\"}"));
        update(ana, group, wedding, "{\"archived\": true}");

        assertProblem(
                record(ana, group, expenseIn("\"groupCategoryId\": \"%s\"".formatted(theirs))),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "group_category_not_found");
        assertProblem(
                record(ana, group, expenseIn("\"groupCategoryId\": \"%s\"".formatted(wedding))),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "group_category_archived");
        assertThat(entriesInGroup(group)).isZero();
    }

    /** Archiving a category leaves the expenses that use it as they are. */
    @Test
    void anArchivedCategoryKeepsItsExpenses() {
        UUID culture = idOf(create(ana, group, "{\"name\": \"Culture\"}"));
        UUID recorded = idOf(record(ana, group, expenseIn("\"groupCategoryId\": \"%s\"".formatted(culture))));

        update(ana, group, culture, "{\"archived\": true}");

        assertThat(JsonPath.<String>read(body(get(ana, recorded)), "$.expense.groupCategory.id"))
                .isEqualTo(culture.toString());
    }

    /**
     * Correcting an expense may keep its archived category, as a personal transaction may: a wrong
     * amount must not wait for the category to be restored. Picking another archived one is refused.
     */
    @Test
    void aCorrectionMayKeepTheArchivedCategoryOfTheVersionItReplaces() {
        UUID culture = idOf(create(ana, group, "{\"name\": \"Culture\"}"));
        UUID wedding = idOf(create(ana, group, "{\"name\": \"Wedding\"}"));
        UUID recorded = idOf(record(ana, group, expenseIn("\"groupCategoryId\": \"%s\"".formatted(culture))));
        update(ana, group, culture, "{\"archived\": true}");
        update(ana, group, wedding, "{\"archived\": true}");

        assertProblem(
                reverse(
                        ana,
                        recorded,
                        "{\"replacement\": " + expenseIn("\"groupCategoryId\": \"%s\"".formatted(wedding)) + "}"),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "group_category_archived");
        MvcTestResult kept = reverse(
                ana,
                recorded,
                "{\"replacement\": " + expenseIn("\"groupCategoryId\": \"%s\"".formatted(culture)) + "}");

        assertThat(kept).hasStatus(HttpStatus.OK);
        assertThat(JsonPath.<String>read(body(kept), "$.expense.groupCategory.id"))
                .isEqualTo(culture.toString());
    }

    private MvcTestResult list(UUID userId, UUID groupId) {
        return mvc.get()
                .uri("/v1/groups/" + groupId + "/categories")
                .with(user(userId.toString()))
                .exchange();
    }

    private MvcTestResult create(UUID userId, UUID groupId, String body) {
        return mvc.post()
                .uri("/v1/groups/" + groupId + "/categories")
                .with(user(userId.toString()))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private MvcTestResult update(UUID userId, UUID groupId, UUID categoryId, String body) {
        return mvc.patch()
                .uri("/v1/groups/" + groupId + "/categories/" + categoryId)
                .with(user(userId.toString()))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private MvcTestResult record(UUID userId, UUID groupId, String body) {
        return mvc.post()
                .uri("/v1/groups/" + groupId + "/expenses")
                .with(user(userId.toString()))
                .with(csrf())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private MvcTestResult reverse(UUID userId, UUID expenseId, String body) {
        return mvc.post()
                .uri("/v1/groups/" + group + "/expenses/" + expenseId + "/reverse")
                .with(user(userId.toString()))
                .with(csrf())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private MvcTestResult get(UUID userId, UUID expenseId) {
        return mvc.get()
                .uri("/v1/groups/" + group + "/expenses/" + expenseId)
                .with(user(userId.toString()))
                .exchange();
    }

    private MvcTestResult listExpenses(UUID userId) {
        return mvc.get()
                .uri("/v1/groups/" + group + "/expenses")
                .with(user(userId.toString()))
                .exchange();
    }

    /** A museum ticket Ana paid, split equally with João, in the category the fragment names. */
    private String expenseIn(@Nullable String category) {
        return """
                {"amount": {"amountMinor": 1800, "currency": "EUR"}, "occurredOn": "%s", "description": "Museum",
                 %s"paidBy": "%s", "split": {"method": "EQUALLY", "members": [{"userId": "%s"}, {"userId": "%s"}]}}""".formatted(DAY, category == null ? "" : category + ", ", ana, ana, joao);
    }

    private void archive(UUID groupId) {
        assertThat(mvc.patch()
                        .uri("/v1/groups/" + groupId)
                        .with(user(ana.toString()))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"archived\": true}")
                        .exchange())
                .hasStatus(HttpStatus.OK);
    }

    private long entriesInGroup(UUID groupId) {
        return jdbc.sql("""
                        SELECT count(*) FROM journal_entries
                        WHERE ledger_id = (SELECT ledger_id FROM groups WHERE id = :id)""").param("id", groupId).query(Long.class).single();
    }

    private UUID newUser(String name) {
        return jdbc.sql("INSERT INTO users (email, name) VALUES (:email, :name) RETURNING id")
                .param("email", "categories-" + UUID.randomUUID() + "@example.com")
                .param("name", name)
                .query(UUID.class)
                .single();
    }

    private UUID groupOf(UUID userId) {
        MvcTestResult created = mvc.post()
                .uri("/v1/groups")
                .with(user(userId.toString()))
                .with(csrf())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"Porto weekend\"}")
                .exchange();
        assertThat(created).hasStatus(HttpStatus.CREATED);
        return idOf(created);
    }

    /** What accepting an invite does: a member account, and the member's row. */
    private void addMember(UUID groupId, UUID userId) {
        transactions.executeWithoutResult(status -> {
            Ledger groupLedger = ledger.findLedger(LedgerOwner.group(groupId)).orElseThrow();
            Account account = ledger.openAccount(
                    new NewAccount(groupLedger.id(), AccountKind.GROUP_MEMBER, null, Groups.MEMBER_ACCOUNT, EUR));
            jdbc.sql("INSERT INTO group_members (group_id, user_id, account_id) VALUES (:group, :user, :account)")
                    .param("group", groupId)
                    .param("user", userId)
                    .param("account", account.id())
                    .update();
        });
    }

    private static UUID idOf(MvcTestResult result) {
        return UUID.fromString(JsonPath.read(body(result), "$.id"));
    }

    private static String body(MvcTestResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    /** {@code code} null: only the status is checked. */
    private static void assertProblem(MvcTestResult result, HttpStatus status, @Nullable String code) {
        assertThat(result).hasStatus(status);
        if (code != null) {
            assertThat(result)
                    .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                    .bodyJson()
                    .extractingPath("$.code")
                    .isEqualTo(code);
        }
    }
}
