package io.github.muzachio.moneytrail;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.jayway.jsonpath.JsonPath;
import io.github.muzachio.moneytrail.OpenApiIdInputs.IdInput;
import io.github.muzachio.moneytrail.identity.UserSignedIn;
import io.github.muzachio.moneytrail.ledger.Account;
import io.github.muzachio.moneytrail.ledger.AccountKind;
import io.github.muzachio.moneytrail.ledger.LedgerOwner;
import io.github.muzachio.moneytrail.ledger.LedgerService;
import io.github.muzachio.moneytrail.ledger.NewAccount;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Nobody reaches another person's money (docs/architecture.md, "Security"). For every id that a
 * request can carry in {@code api/openapi.yaml}, in its path, its query or its body, someone who has
 * no right to the resource behind it gets exactly the answer an id that does not exist gets, and
 * nothing is written. "Someone" is another user, someone outside a group, a former member, and the
 * owner using an id of the wrong ledger: a group's account in a personal request, a personal account
 * as a group.
 *
 * <p>{@link #everyIdARequestCanCarryHasACase} reads the spec, so an endpoint that takes an id fails
 * the build until it has a case here.
 */
@AutoConfigureMockMvc
class CrossTenantAuthorizationTests extends PostgresIntegrationTest {

    private static final Path SPEC = Path.of("../api/openapi.yaml");
    private static final Currency EUR = Currency.getInstance("EUR");
    private static final ZoneId LISBON = ZoneId.of("Europe/Lisbon");

    /** What an id names, which decides who tries it and with what. */
    enum Kind {
        ACCOUNT,
        CATEGORY,
        TRANSACTION,
        GROUP,
        INVITE,
        /**
         * A user named as a member of Ana's group: who paid an expense or is in its split, who paid a
         * settlement or was paid.
         */
        MEMBER,
        /** An expense under the path of Ana's group. */
        EXPENSE,
        /** A settlement under the path of Ana's group. */
        SETTLEMENT,
        /** A category of Ana's group's own (#132), under its path or in an expense's body. */
        GROUP_CATEGORY,
        /** A receipt Ana recorded (#139). */
        RECEIPT,
        /** A recurring rule of Ana's (#141). */
        RECURRING_RULE,
        /** A statement Ana uploaded (#147). */
        IMPORT,
        /** A device Ana turned notifications on for (#143). */
        DEVICE
    }

    /**
     * One request carrying {@code id} where the case says, sent by {@code by}, whose own data fills the
     * rest. A request about a group's member or expense goes to Ana's group, {@code f.group()}.
     */
    @FunctionalInterface
    interface Request {
        MvcTestResult send(Fixture f, Person by, UUID id);
    }

    /**
     * {@code mixedParents} is for a path id under another one, such as an expense under its group
     * (#88). {@link #check} has it make a child in one of the owner's groups and send it under the
     * owner's other group, which must answer like an unknown id too. The suite requires it for
     * every such id in the spec.
     */
    record Case(Kind kind, Request request, @Nullable MixedParents mixedParents) {

        Case(Kind kind, Request request) {
            this(kind, request, null);
        }
    }

    /** How to make a child of a group, and to send a child id under a group's path. */
    record MixedParents(ChildFactory child, ParentRequest request) {}

    @FunctionalInterface
    interface ChildFactory {
        /** Makes a child of {@code groupId}, such as an expense, through the API, and returns its id. */
        UUID create(Person owner, UUID groupId);
    }

    @FunctionalInterface
    interface ParentRequest {
        MvcTestResult send(Person by, UUID groupId, UUID childId);
    }

    /**
     * Everyone has data of their own, a group and two recurring rules of their own included, to fill
     * what a case does not test: {@code rule} an expense's, {@code transferRule} a transfer's, and
     * {@code statement} an uploaded file with one expense on line 2, its columns mapped.
     */
    record Person(
            UUID id,
            UUID account,
            UUID otherAccount,
            UUID category,
            UUID transaction,
            UUID group,
            UUID rule,
            UUID transferRule,
            UUID statement) {}

    /**
     * Ana owns everything. Bea is another user, a stranger to Ana's group. Rita was a member of the
     * group and left. Ana's account in the group's ledger and an expense of the group are ids of the
     * wrong ledger for her personal requests, and the reversal of another expense is an entry of the
     * group that is neither an expense nor a settlement. João is the other member of the group; Ana
     * paid him back part of what he paid for her, in {@code groupSettlement}. Ana is in a second group
     * too, whose children must not be reached under the first group's path. {@code invite} is a link to
     * Ana's own group. {@code groupCategory} is a category of the first group's own, and {@code
     * strangerGroupCategory} one of Bea's own group. {@code receipt} is a receipt Ana recorded, and
     * {@code device} a device she turned notifications on for.
     */
    record Fixture(
            Person ana,
            Person bea,
            Person rita,
            UUID joao,
            UUID group,
            UUID groupAccount,
            UUID groupExpense,
            UUID groupSettlement,
            UUID groupReversal,
            UUID otherGroup,
            UUID invite,
            UUID groupCategory,
            UUID strangerGroupCategory,
            UUID receipt,
            UUID device) {}

    record Attempt(String who, Person by, UUID id) {}

    private static final String IMPORT_MAPPING = """
            {"dateColumn": 0, "descriptionColumn": 1, "amountColumn": 2, "moneyOut": "MINUS"}""";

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

    private final Map<String, Case> cases = Map.ofEntries(
            entry("createImport query.accountId", new Case(Kind.ACCOUNT, (f, by, id) -> upload(id, by.id()))),
            entry("getImport path.id", new Case(Kind.IMPORT, (f, by, id) -> get("/v1/imports/" + id, by.id()))),
            entry("discardImport path.id", new Case(Kind.IMPORT, (f, by, id) -> delete("/v1/imports/" + id, by.id()))),
            entry(
                    "mapImportColumns path.id",
                    new Case(
                            Kind.IMPORT,
                            (f, by, id) -> put("/v1/imports/" + id + "/mapping", by.id(), IMPORT_MAPPING))),
            entry(
                    "confirmImport path.id",
                    new Case(Kind.IMPORT, (f, by, id) -> confirm(id, by, "categoryId", by.category()))),
            entry(
                    "confirmImport body.rows[].categoryId",
                    new Case(Kind.CATEGORY, (f, by, id) -> confirm(by.statement(), by, "categoryId", id))),
            entry(
                    "confirmImport body.rows[].transferAccountId",
                    new Case(Kind.ACCOUNT, (f, by, id) -> confirm(by.statement(), by, "transferAccountId", id))),
            entry(
                    "updateAccount path.id",
                    new Case(Kind.ACCOUNT, (f, by, id) -> patch("/v1/accounts/" + id, by.id(), """
                    {"name": "Taken"}"""))),
            entry(
                    "updateCategory path.id",
                    new Case(Kind.CATEGORY, (f, by, id) -> patch("/v1/categories/" + id, by.id(), """
                    {"name": "Taken"}"""))),
            entry(
                    "listTransactions query.accountId",
                    new Case(Kind.ACCOUNT, (f, by, id) -> get("/v1/transactions?accountId=" + id, by.id()))),
            entry(
                    "exportTransactions query.accountId",
                    new Case(
                            Kind.ACCOUNT,
                            (f, by, id) -> get(
                                    "/v1/transactions/export?from=2026-01-01&to=2026-12-31&accountId=" + id, by.id()))),
            entry(
                    "listTransactions query.categoryId",
                    new Case(Kind.CATEGORY, (f, by, id) -> get("/v1/transactions?categoryId=" + id, by.id()))),
            entry(
                    "createTransaction body.accountId",
                    new Case(
                            Kind.ACCOUNT,
                            (f, by, id) -> post("/v1/transactions", by.id(), expense(by.category(), id)))),
            entry(
                    "createTransaction body.categoryId",
                    new Case(
                            Kind.CATEGORY,
                            (f, by, id) -> post("/v1/transactions", by.id(), expense(id, by.account())))),
            entry(
                    "createTransaction body.fromAccountId",
                    new Case(
                            Kind.ACCOUNT,
                            (f, by, id) -> post("/v1/transactions", by.id(), transfer(id, by.otherAccount())))),
            entry(
                    "createTransaction body.toAccountId",
                    new Case(
                            Kind.ACCOUNT,
                            (f, by, id) -> post("/v1/transactions", by.id(), transfer(by.otherAccount(), id)))),
            entry(
                    "getTransaction path.id",
                    new Case(Kind.TRANSACTION, (f, by, id) -> get("/v1/transactions/" + id, by.id()))),
            entry(
                    "reverseTransaction path.id",
                    new Case(
                            Kind.TRANSACTION,
                            (f, by, id) -> post("/v1/transactions/" + id + "/reverse", by.id(), "{}"))),
            // A personal expense is no group's, so the owner's own transaction gets account_change_refused.
            entry(
                    "changeTransactionAccount path.id",
                    new Case(
                            Kind.TRANSACTION,
                            (f, by, id) ->
                                    post("/v1/transactions/" + id + "/account", by.id(), """
                            {"accountId": "%s"}""".formatted(by.account())))),
            entry(
                    "changeTransactionAccount body.accountId",
                    new Case(
                            Kind.ACCOUNT,
                            (f, by, id) -> post(
                                    "/v1/transactions/" + by.transaction() + "/account", by.id(), """
                            {"accountId": "%s"}""".formatted(id)))),
            entry(
                    "getGroupMirror path.id",
                    new Case(Kind.GROUP, (f, by, id) -> get("/v1/groups/" + id + "/mirror", by.id()))),
            entry(
                    "turnOnGroupMirror path.id",
                    new Case(
                            Kind.GROUP,
                            (f, by, id) ->
                                    put("/v1/groups/" + id + "/mirror", by.id(), mirror(by.category(), by.account())))),
            entry(
                    "turnOnGroupMirror body.categoryId",
                    new Case(
                            Kind.CATEGORY,
                            (f, by, id) ->
                                    put("/v1/groups/" + by.group() + "/mirror", by.id(), mirror(id, by.account())))),
            entry(
                    "turnOnGroupMirror body.accountId",
                    new Case(
                            Kind.ACCOUNT,
                            (f, by, id) ->
                                    put("/v1/groups/" + by.group() + "/mirror", by.id(), mirror(by.category(), id)))),
            entry(
                    "turnOffGroupMirror path.id",
                    new Case(Kind.GROUP, (f, by, id) -> delete("/v1/groups/" + id + "/mirror", by.id()))),
            entry(
                    "reverseTransaction body.replacement.accountId",
                    new Case(Kind.ACCOUNT, (f, by, id) -> reverse(by, expense(by.category(), id)))),
            entry(
                    "reverseTransaction body.replacement.categoryId",
                    new Case(Kind.CATEGORY, (f, by, id) -> reverse(by, expense(id, by.account())))),
            entry(
                    "reverseTransaction body.replacement.fromAccountId",
                    new Case(Kind.ACCOUNT, (f, by, id) -> reverse(by, transfer(id, by.otherAccount())))),
            entry(
                    "reverseTransaction body.replacement.toAccountId",
                    new Case(Kind.ACCOUNT, (f, by, id) -> reverse(by, transfer(by.otherAccount(), id)))),
            entry("getGroup path.id", new Case(Kind.GROUP, (f, by, id) -> get("/v1/groups/" + id, by.id()))),
            entry("updateGroup path.id", new Case(Kind.GROUP, (f, by, id) -> patch("/v1/groups/" + id, by.id(), """
                    {"name": "Taken", "archived": true}"""))),
            entry(
                    "leaveGroup path.id",
                    new Case(Kind.GROUP, (f, by, id) -> post("/v1/groups/" + id + "/leave", by.id(), null))),
            entry(
                    "createInvite path.id",
                    new Case(Kind.GROUP, (f, by, id) -> post("/v1/groups/" + id + "/invites", by.id(), null))),
            entry(
                    "listInvites path.id",
                    new Case(Kind.GROUP, (f, by, id) -> get("/v1/groups/" + id + "/invites", by.id()))),
            // The group is what is tried here, so any link id will do: a member gets invite_not_found.
            entry(
                    "revokeInvite path.id",
                    new Case(
                            Kind.GROUP,
                            (f, by, id) -> delete("/v1/groups/" + id + "/invites/" + UUID.randomUUID(), by.id()))),
            entry(
                    "revokeInvite path.inviteId",
                    new Case(
                            Kind.INVITE,
                            (f, by, id) -> delete("/v1/groups/" + by.group() + "/invites/" + id, by.id()),
                            new MixedParents(
                                    (owner, groupId) ->
                                            idOf(post("/v1/groups/" + groupId + "/invites", owner.id(), null)),
                                    (by, groupId, inviteId) ->
                                            delete("/v1/groups/" + groupId + "/invites/" + inviteId, by.id())))),
            entry(
                    "listGroupExpenses path.id",
                    new Case(Kind.GROUP, (f, by, id) -> get("/v1/groups/" + id + "/expenses", by.id()))),
            entry(
                    "listGroupCategories path.id",
                    new Case(Kind.GROUP, (f, by, id) -> get("/v1/groups/" + id + "/categories", by.id()))),
            entry(
                    "createGroupCategory path.id",
                    new Case(Kind.GROUP, (f, by, id) -> post("/v1/groups/" + id + "/categories", by.id(), """
                            {"name": "Theatre"}"""))),
            entry(
                    "updateGroupCategory path.id",
                    new Case(
                            Kind.GROUP,
                            (f, by, id) ->
                                    patch("/v1/groups/" + id + "/categories/" + f.groupCategory(), by.id(), """
                                    {"name": "Theatre"}"""))),
            entry(
                    "updateGroupCategory path.categoryId",
                    new Case(
                            Kind.GROUP_CATEGORY,
                            (f, by, id) -> patch(groupCategories(f) + "/" + id, by.id(), """
                                    {"name": "Theatre"}"""),
                            new MixedParents(
                                    this::groupCategoryIn,
                                    (by, groupId, childId) ->
                                            patch("/v1/groups/" + groupId + "/categories/" + childId, by.id(), """
                                            {"name": "Theatre"}""")))),
            entry(
                    "createGroupExpense body.groupCategoryId",
                    new Case(
                            Kind.GROUP_CATEGORY,
                            (f, by, id) -> post(expenses(f), by.id(), groupExpenseIn(id, by.id(), by.id())))),
            entry(
                    "reverseGroupExpense body.replacement.groupCategoryId",
                    new Case(
                            Kind.GROUP_CATEGORY,
                            (f, by, id) -> reverseGroupExpense(f, by, groupExpenseIn(id, by.id(), by.id())))),
            entry(
                    "createGroupExpense path.id",
                    new Case(
                            Kind.GROUP,
                            (f, by, id) ->
                                    post("/v1/groups/" + id + "/expenses", by.id(), groupExpense(by.id(), by.id())))),
            entry(
                    "createGroupExpense body.paidBy",
                    new Case(Kind.MEMBER, (f, by, id) -> post(expenses(f), by.id(), groupExpense(id, by.id())))),
            entry(
                    "createGroupExpense body.split.members[].userId",
                    new Case(Kind.MEMBER, (f, by, id) -> post(expenses(f), by.id(), groupExpense(by.id(), id)))),
            entry(
                    "getGroupExpense path.id",
                    new Case(
                            Kind.GROUP,
                            (f, by, id) -> get("/v1/groups/" + id + "/expenses/" + f.groupExpense(), by.id()))),
            entry(
                    "getGroupExpense path.expenseId",
                    new Case(
                            Kind.EXPENSE,
                            (f, by, id) -> get(expenses(f) + "/" + id, by.id()),
                            new MixedParents(
                                    this::expenseIn,
                                    (by, groupId, childId) ->
                                            get("/v1/groups/" + groupId + "/expenses/" + childId, by.id())))),
            entry(
                    "reverseGroupExpense path.id",
                    new Case(
                            Kind.GROUP,
                            (f, by, id) -> post(
                                    "/v1/groups/" + id + "/expenses/" + f.groupExpense() + "/reverse", by.id(), "{}"))),
            entry(
                    "reverseGroupExpense path.expenseId",
                    new Case(
                            Kind.EXPENSE,
                            (f, by, id) -> post(expenses(f) + "/" + id + "/reverse", by.id(), "{}"),
                            new MixedParents(
                                    this::expenseIn,
                                    (by, groupId, childId) -> post(
                                            "/v1/groups/" + groupId + "/expenses/" + childId + "/reverse",
                                            by.id(),
                                            "{}")))),
            entry(
                    "reverseGroupExpense body.replacement.paidBy",
                    new Case(Kind.MEMBER, (f, by, id) -> reverseGroupExpense(f, by, groupExpense(id, by.id())))),
            entry(
                    "reverseGroupExpense body.replacement.split.members[].userId",
                    new Case(Kind.MEMBER, (f, by, id) -> reverseGroupExpense(f, by, groupExpense(by.id(), id)))),
            entry(
                    "getGroupBalances path.id",
                    new Case(Kind.GROUP, (f, by, id) -> get("/v1/groups/" + id + "/balances", by.id()))),
            entry(
                    "getSettleUp path.id",
                    new Case(Kind.GROUP, (f, by, id) -> get("/v1/groups/" + id + "/settle-up", by.id()))),
            entry(
                    "listGroupActivity path.id",
                    new Case(Kind.GROUP, (f, by, id) -> get("/v1/groups/" + id + "/activity", by.id()))),
            entry(
                    "getGroupSpending path.id",
                    new Case(
                            Kind.GROUP,
                            (f, by, id) -> get("/v1/groups/" + id + "/spending?groupBy=category", by.id()))),
            // Paying someone who is in no group: a member of the group in the path gets member_not_found.
            entry(
                    "createSettlement path.id",
                    new Case(
                            Kind.GROUP,
                            (f, by, id) -> post(
                                    "/v1/groups/" + id + "/settlements",
                                    by.id(),
                                    settlement(by.id(), UUID.randomUUID())))),
            entry(
                    "createSettlement body.from",
                    new Case(Kind.MEMBER, (f, by, id) -> post(settlements(f), by.id(), settlement(id, f.joao())))),
            entry(
                    "createSettlement body.to",
                    new Case(Kind.MEMBER, (f, by, id) -> post(settlements(f), by.id(), settlement(f.joao(), id)))),
            entry(
                    "getSettlement path.id",
                    new Case(
                            Kind.GROUP,
                            (f, by, id) -> get("/v1/groups/" + id + "/settlements/" + f.groupSettlement(), by.id()))),
            entry(
                    "getSettlement path.settlementId",
                    new Case(
                            Kind.SETTLEMENT,
                            (f, by, id) -> get(settlements(f) + "/" + id, by.id()),
                            new MixedParents(
                                    this::settlementIn,
                                    (by, groupId, childId) ->
                                            get("/v1/groups/" + groupId + "/settlements/" + childId, by.id())))),
            entry(
                    "reverseSettlement path.id",
                    new Case(
                            Kind.GROUP,
                            (f, by, id) -> post(
                                    "/v1/groups/" + id + "/settlements/" + f.groupSettlement() + "/reverse",
                                    by.id(),
                                    "{}"))),
            entry(
                    "reverseSettlement path.settlementId",
                    new Case(
                            Kind.SETTLEMENT,
                            (f, by, id) -> post(settlements(f) + "/" + id + "/reverse", by.id(), "{}"),
                            new MixedParents(
                                    this::settlementIn,
                                    (by, groupId, childId) -> post(
                                            "/v1/groups/" + groupId + "/settlements/" + childId + "/reverse",
                                            by.id(),
                                            "{}")))),
            entry(
                    "reverseSettlement body.replacement.from",
                    new Case(Kind.MEMBER, (f, by, id) -> reverseSettlement(f, by, settlement(id, f.joao())))),
            entry(
                    "reverseSettlement body.replacement.to",
                    new Case(Kind.MEMBER, (f, by, id) -> reverseSettlement(f, by, settlement(f.joao(), id)))),
            entry(
                    "createReceipt body.accountId",
                    new Case(Kind.ACCOUNT, (f, by, id) -> post("/v1/invoices", by.id(), receipt(id, by.category())))),
            entry(
                    "createReceipt body.categoryId",
                    new Case(Kind.CATEGORY, (f, by, id) -> post("/v1/invoices", by.id(), receipt(by.account(), id)))),
            entry("getReceipt path.id", new Case(Kind.RECEIPT, (f, by, id) -> get("/v1/invoices/" + id, by.id()))),
            entry(
                    "removeNotificationDevice path.id",
                    new Case(Kind.DEVICE, (f, by, id) -> delete("/v1/notifications/devices/" + id, by.id()))),
            entry(
                    "setBudget path.categoryId",
                    new Case(Kind.CATEGORY, (f, by, id) -> put("/v1/budgets/" + id, by.id(), """
                    {"limit": {"amountMinor": 30000, "currency": "EUR"}}"""))),
            entry(
                    "removeBudget path.categoryId",
                    new Case(Kind.CATEGORY, (f, by, id) -> delete("/v1/budgets/" + id, by.id()))),
            entry(
                    "createRecurringRule body.accountId",
                    new Case(
                            Kind.ACCOUNT,
                            (f, by, id) -> post("/v1/recurring-rules", by.id(), recurringExpense(by.category(), id)))),
            entry(
                    "createRecurringRule body.categoryId",
                    new Case(
                            Kind.CATEGORY,
                            (f, by, id) -> post("/v1/recurring-rules", by.id(), recurringExpense(id, by.account())))),
            entry(
                    "createRecurringRule body.fromAccountId",
                    new Case(
                            Kind.ACCOUNT,
                            (f, by, id) ->
                                    post("/v1/recurring-rules", by.id(), recurringTransfer(id, by.otherAccount())))),
            entry(
                    "createRecurringRule body.toAccountId",
                    new Case(
                            Kind.ACCOUNT,
                            (f, by, id) ->
                                    post("/v1/recurring-rules", by.id(), recurringTransfer(by.otherAccount(), id)))),
            entry(
                    "getRecurringRule path.id",
                    new Case(Kind.RECURRING_RULE, (f, by, id) -> get("/v1/recurring-rules/" + id, by.id()))),
            entry(
                    "updateRecurringRule path.id",
                    new Case(Kind.RECURRING_RULE, (f, by, id) -> patch("/v1/recurring-rules/" + id, by.id(), """
                    {"description": "Taken"}"""))),
            // Each person changes a rule of their own, which then names the id tried.
            entry(
                    "updateRecurringRule body.accountId",
                    new Case(
                            Kind.ACCOUNT,
                            (f, by, id) -> patch("/v1/recurring-rules/" + by.rule(), by.id(), """
                    {"accountId": "%s"}""".formatted(id)))),
            entry(
                    "updateRecurringRule body.categoryId",
                    new Case(
                            Kind.CATEGORY,
                            (f, by, id) -> patch("/v1/recurring-rules/" + by.rule(), by.id(), """
                    {"categoryId": "%s"}""".formatted(id)))),
            entry(
                    "updateRecurringRule body.fromAccountId",
                    new Case(
                            Kind.ACCOUNT,
                            (f, by, id) -> patch("/v1/recurring-rules/" + by.transferRule(), by.id(), """
                            {"fromAccountId": "%s", "toAccountId": "%s"}""".formatted(
                                            id, by.otherAccount())))),
            entry(
                    "updateRecurringRule body.toAccountId",
                    new Case(
                            Kind.ACCOUNT,
                            (f, by, id) -> patch("/v1/recurring-rules/" + by.transferRule(), by.id(), """
                            {"fromAccountId": "%s", "toAccountId": "%s"}""".formatted(
                                            by.otherAccount(), id)))));

    @Test
    void everyIdARequestCanCarryHasACase() throws IOException {
        Set<IdInput> inputs = OpenApiIdInputs.of(SPEC);
        Set<String> inSpec = inputs.stream().map(IdInput::key).collect(Collectors.toSet());

        assertThat(inSpec)
                .as("ids in api/openapi.yaml without a cross-tenant case")
                .isSubsetOf(cases.keySet());
        assertThat(cases.keySet())
                .as("cases for ids no longer in api/openapi.yaml")
                .isSubsetOf(inSpec);
        assertThat(inputs)
                .filteredOn(IdInput::nestedPath)
                .as("ids under another id's path need a case that sends them under another parent")
                .allSatisfy(input -> assertThat(cases.get(input.key()))
                        .isNotNull()
                        .extracting(Case::mixedParents)
                        .isNotNull());
    }

    @TestFactory
    Stream<DynamicTest> nobodyReachesWhatIsNotTheirs() {
        return cases.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> DynamicTest.dynamicTest(entry.getKey(), () -> check(entry.getValue())));
    }

    /**
     * The real nested endpoints refuse another group's child, so the mixed-parents check is also tried
     * on a stand-in for one that ignores its parent: it finds another group's child under any path,
     * which the check must report.
     */
    @Test
    void theMixedParentsCheckReportsAChildFoundUnderAnotherGroup() {
        Fixture fixture = fixture();
        MixedParents ignoresItsParent = new MixedParents(
                (owner, groupId) -> groupId, (by, groupId, childId) -> get("/v1/groups/" + childId, by.id()));
        SoftAssertions softly = new SoftAssertions();

        checkMixedParents(ignoresItsParent, fixture, softly);

        assertThat(softly.errorsCollected())
                .singleElement()
                .extracting(Throwable::getMessage)
                .asString()
                .contains("another group's child: answered like an unknown id");
    }

    /**
     * Each attempt must get what the same person gets for an id that does not exist, a "not found"
     * code, and leave the database as it was. Last, the owner sending their own id must not get that
     * answer, so the case does reach the resource.
     */
    private void check(Case testCase) {
        Fixture fixture = fixture();
        SoftAssertions softly = new SoftAssertions();
        MixedParents mixedParents = testCase.mixedParents();
        if (mixedParents != null) {
            checkMixedParents(mixedParents, fixture, softly);
        }
        for (Attempt attempt : attempts(testCase.kind(), fixture)) {
            Answer unknown = Answer.of(testCase.request().send(fixture, attempt.by(), UUID.randomUUID()));
            softly.assertThat(unknown.code())
                    .as("%s: an unknown id answers a not-found code", attempt.who())
                    .endsWith("_not_found");

            String before = settledSnapshot();
            Answer answer = Answer.of(testCase.request().send(fixture, attempt.by(), attempt.id()));
            softly.assertThat(answer)
                    .as("%s: answered like an unknown id", attempt.who())
                    .isEqualTo(unknown);
            softly.assertThat(snapshot())
                    .as("%s: nothing written", attempt.who())
                    .isEqualTo(before);
        }
        Answer unknown = Answer.of(testCase.request().send(fixture, fixture.ana(), UUID.randomUUID()));
        Answer own = Answer.of(testCase.request().send(fixture, fixture.ana(), own(testCase.kind(), fixture)));
        softly.assertThat(own).as("the owner's own id is found").isNotEqualTo(unknown);
        softly.assertAll();
    }

    /**
     * A child of Ana's other group, sent under her first group's path, gets what an unknown child
     * gets there and writes nothing; under its own group it is found.
     */
    private void checkMixedParents(MixedParents mixedParents, Fixture f, SoftAssertions softly) {
        UUID child = mixedParents.child().create(f.ana(), f.otherGroup());
        Answer unknown = Answer.of(mixedParents.request().send(f.ana(), f.group(), UUID.randomUUID()));
        softly.assertThat(unknown.code())
                .as("another group's child: an unknown child answers a not-found code")
                .endsWith("_not_found");

        String before = settledSnapshot();
        Answer answer = Answer.of(mixedParents.request().send(f.ana(), f.group(), child));
        softly.assertThat(answer)
                .as("another group's child: answered like an unknown id")
                .isEqualTo(unknown);
        softly.assertThat(snapshot())
                .as("another group's child: nothing written")
                .isEqualTo(before);

        Answer underItsOwnGroup = Answer.of(mixedParents.request().send(f.ana(), f.otherGroup(), child));
        softly.assertThat(underItsOwnGroup)
                .as("the child under its own group is found")
                .isNotEqualTo(unknown);
    }

    private static List<Attempt> attempts(Kind kind, Fixture f) {
        return switch (kind) {
            case ACCOUNT ->
                List.of(
                        new Attempt("another user's account", f.bea(), f.ana().account()),
                        new Attempt("a member using the group's account", f.ana(), f.groupAccount()));
            case CATEGORY ->
                List.of(
                        new Attempt("another user's category", f.bea(), f.ana().category()),
                        new Attempt("a member using the group's account", f.ana(), f.groupAccount()));
            case TRANSACTION ->
                List.of(
                        new Attempt(
                                "another user's transaction", f.bea(), f.ana().transaction()),
                        new Attempt("a member using an expense of the group", f.ana(), f.groupExpense()));
            case GROUP ->
                List.of(
                        new Attempt("someone outside the group", f.bea(), f.group()),
                        new Attempt("a former member", f.rita(), f.group()),
                        new Attempt(
                                "the owner using a personal account as a group",
                                f.ana(),
                                f.ana().account()));
            case INVITE -> List.of(new Attempt("another user's link, under a group of their own", f.bea(), f.invite()));
            case MEMBER ->
                List.of(
                        new Attempt(
                                "a member naming someone outside the group",
                                f.ana(),
                                f.bea().id()),
                        new Attempt(
                                "a member naming a former member",
                                f.ana(),
                                f.rita().id()),
                        new Attempt("a member naming a member account", f.ana(), f.groupAccount()));
            case EXPENSE ->
                List.of(
                        new Attempt("someone outside the group", f.bea(), f.groupExpense()),
                        new Attempt("a former member", f.rita(), f.groupExpense()),
                        new Attempt(
                                "a member using a personal transaction as an expense",
                                f.ana(),
                                f.ana().transaction()),
                        new Attempt("a member using a settlement as an expense", f.ana(), f.groupSettlement()),
                        new Attempt("a member using a reversal as an expense", f.ana(), f.groupReversal()));
            case SETTLEMENT ->
                List.of(
                        new Attempt("someone outside the group", f.bea(), f.groupSettlement()),
                        new Attempt("a former member", f.rita(), f.groupSettlement()),
                        new Attempt(
                                "a member using a personal transaction as a settlement",
                                f.ana(),
                                f.ana().transaction()),
                        new Attempt("a member using an expense as a settlement", f.ana(), f.groupExpense()),
                        new Attempt("a member using a reversal as a settlement", f.ana(), f.groupReversal()));
            case GROUP_CATEGORY ->
                List.of(
                        new Attempt("someone outside the group", f.bea(), f.groupCategory()),
                        new Attempt("a former member", f.rita(), f.groupCategory()),
                        new Attempt(
                                "a member using a personal category as the group's",
                                f.ana(),
                                f.ana().category()),
                        new Attempt("a member using another group's category", f.ana(), f.strangerGroupCategory()));
            case RECEIPT ->
                List.of(
                        new Attempt("another user's receipt", f.bea(), f.receipt()),
                        new Attempt(
                                "the owner using a transaction's id as a receipt's",
                                f.ana(),
                                f.ana().transaction()));
            case RECURRING_RULE ->
                List.of(
                        new Attempt("another user's rule", f.bea(), f.ana().rule()),
                        new Attempt(
                                "the owner using a transaction's id as a rule's",
                                f.ana(),
                                f.ana().transaction()));
            case IMPORT ->
                List.of(
                        new Attempt("another user's import", f.bea(), f.ana().statement()),
                        new Attempt(
                                "the owner using a transaction's id as an import's",
                                f.ana(),
                                f.ana().transaction()));
            case DEVICE ->
                List.of(
                        new Attempt("another user's device", f.bea(), f.device()),
                        new Attempt(
                                "the owner using a transaction's id as a device's",
                                f.ana(),
                                f.ana().transaction()));
        };
    }

    private static UUID own(Kind kind, Fixture f) {
        return switch (kind) {
            case ACCOUNT -> f.ana().account();
            case CATEGORY -> f.ana().category();
            case TRANSACTION -> f.ana().transaction();
            case GROUP -> f.group();
            case INVITE -> f.invite();
            case MEMBER -> f.ana().id();
            case EXPENSE -> f.groupExpense();
            case SETTLEMENT -> f.groupSettlement();
            case GROUP_CATEGORY -> f.groupCategory();
            case RECEIPT -> f.receipt();
            case RECURRING_RULE -> f.ana().rule();
            case IMPORT -> f.ana().statement();
            case DEVICE -> f.device();
        };
    }

    /** The status and the problem's {@code code}, which is all a client can tell apart. */
    record Answer(int status, String code) {

        static Answer of(MvcTestResult result) {
            String body = new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
            String code = body.contains("\"code\"") ? JsonPath.read(body, "$.code") : "";
            return new Answer(result.getResponse().getStatus(), code);
        }
    }

    /**
     * The {@link #snapshot()} to compare an attempt with. What was sent before it, the fixture
     * included, may still have listeners at work after its response, so it waits for them. The one
     * after the attempt does not wait: an event the attempt published must show.
     */
    private String settledSnapshot() {
        await().atMost(Duration.ofSeconds(10))
                .until(() -> jdbc.sql("SELECT count(*) = 0 FROM event_publication")
                        .query(Boolean.class)
                        .single());
        return snapshot();
    }

    /**
     * Everything the requests here could write, in one string: if an attempt changes a row, the
     * string changes. Tests run one at a time, so nothing else writes meanwhile.
     */
    private String snapshot() {
        return jdbc.sql("""
                        SELECT concat_ws(' | ',
                            (SELECT string_agg(id::text || ':' || name || ':' || coalesce(archived_at::text, ''), ','
                                               ORDER BY id) FROM accounts),
                            (SELECT string_agg(account_id::text || ':' || balance_minor, ',' ORDER BY account_id)
                             FROM account_balances),
                            (SELECT count(*) FROM journal_entries),
                            (SELECT count(*) FROM postings),
                            (SELECT count(*) FROM transaction_origins),
                            (SELECT string_agg(id::text || ':' || name || ':' || coalesce(archived_at::text, ''), ','
                                               ORDER BY id) FROM groups),
                            (SELECT string_agg(group_id::text || ':' || user_id || ':' || coalesce(left_at::text, ''), ','
                                               ORDER BY group_id, user_id) FROM group_members),
                            (SELECT string_agg(category_id::text || ':' || icon, ',' ORDER BY category_id)
                             FROM category_icons),
                            (SELECT string_agg(category_id::text || ':' || key, ',' ORDER BY category_id)
                             FROM category_keys),
                            (SELECT string_agg(id::text || ':' || coalesce(revoked_at::text, ''), ',' ORDER BY id)
                             FROM group_invites),
                            (SELECT count(*) FROM expense_splits),
                            (SELECT count(*) FROM expense_categories),
                            (SELECT string_agg(id::text || ':' || name || ':' || icon || ':' || coalesce(archived_at::text, ''), ','
                                               ORDER BY id) FROM group_categories),
                            (SELECT count(*) FROM settlements),
                            (SELECT count(*) FROM receipts),
                            (SELECT string_agg(user_id::text || ':' || tax_id || ':' || name || ':'
                                               || coalesce(category_id::text, ''), ',' ORDER BY user_id, tax_id)
                             FROM merchants),
                            (SELECT string_agg(row_to_json(stored)::text, ',' ORDER BY id) FROM recurring_rules stored),
                            (SELECT count(*) FROM recurring_occurrences),
                            (SELECT string_agg(id::text || ':' || status || ':' || coalesce(mapping::text, ''), ','
                                               ORDER BY id) FROM imports),
                            (SELECT count(*) FROM import_mappings),
                            (SELECT string_agg(row_to_json(stored)::text, ',' ORDER BY id) FROM push_subscriptions stored),
                            (SELECT string_agg(row_to_json(stored)::text, ','
                                               ORDER BY user_id, category_id, from_month) FROM budgets stored),
                            (SELECT count(*) FROM budget_alerts),
                            (SELECT count(*) FROM imported_rows),
                            (SELECT count(*) FROM import_categories),
                            (SELECT count(*) FROM event_publication),
                            (SELECT count(*) FROM idempotency_keys))""").query(String.class).single();
    }

    private Fixture fixture() {
        Person ana = person("Ana");
        Person bea = person("Bea");
        Person rita = person("Rita");
        UUID joao = signedInUser("João");

        UUID group = idOf(post("/v1/groups", ana.id(), """
                {"name": "Flat"}"""));
        UUID groupLedger =
                ledger.findLedger(LedgerOwner.group(group)).orElseThrow().id();
        UUID groupAccount = memberAccount(group, ana.id());
        addMember(group, groupLedger, joao);
        addMember(group, groupLedger, rita.id());
        assertThat(post("/v1/groups/" + group + "/leave", rita.id(), null)
                        .getResponse()
                        .getStatus())
                .isEqualTo(204);
        // João paid 10.00 for Ana, twice; the second expense was reversed.
        String expenses = "/v1/groups/" + group + "/expenses";
        UUID groupExpense = idOf(post(expenses, joao, groupExpense(joao, ana.id())));
        UUID reversed = idOf(post(expenses, joao, groupExpense(joao, ana.id())));
        MvcTestResult reversal = post(expenses + "/" + reversed + "/reverse", joao, "{}");
        assertThat(reversal.getResponse().getStatus())
                .as("setting up the fixture")
                .isEqualTo(200);
        String reversalId = JsonPath.read(
                new String(reversal.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8),
                "$.trail[1].entryId");
        // Ana paid João back 4.00 of the 10.00.
        UUID groupSettlement = idOf(post("/v1/groups/" + group + "/settlements", ana.id(), settlement(ana.id(), joao)));
        UUID otherGroup = idOf(post("/v1/groups", ana.id(), """
                {"name": "Trip"}"""));
        UUID invite = idOf(post("/v1/groups/" + ana.group() + "/invites", ana.id(), null));
        UUID groupCategory = groupCategoryIn(ana, group);
        UUID strangerGroupCategory = groupCategoryIn(bea, bea.group());
        UUID receipt = idOf(post("/v1/invoices", ana.id(), receipt(ana.account(), ana.category())));
        return new Fixture(
                ana,
                bea,
                rita,
                joao,
                group,
                groupAccount,
                groupExpense,
                groupSettlement,
                UUID.fromString(reversalId),
                otherGroup,
                invite,
                groupCategory,
                strangerGroupCategory,
                receipt,
                deviceOf(ana.id()));
    }

    /**
     * A device with the keys of RFC 8291's example, at an address of its own. Registering one answers
     * 200 and not 201, since it may be an update.
     */
    private UUID deviceOf(UUID userId) {
        MvcTestResult registered = post("/v1/notifications/devices", userId, """
                {"endpoint": "https://web.push.apple.com/%s", "language": "pt-PT", "keys": {
                 "p256dh": "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4",
                 "auth": "BTBZMqHH6r4Tts7J_aSIgg"}}""".formatted(UUID.randomUUID()));
        assertThat(registered.getResponse().getStatus())
                .as("setting up the fixture")
                .isEqualTo(200);
        String id = JsonPath.read(
                new String(registered.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8), "$.id");
        return UUID.fromString(id);
    }

    /** A category of {@code groupId}'s own, created by {@code owner} through the API. */
    private UUID groupCategoryIn(Person owner, UUID groupId) {
        return idOf(post("/v1/groups/" + groupId + "/categories", owner.id(), """
                {"name": "Culture"}"""));
    }

    private static String groupCategories(Fixture f) {
        return "/v1/groups/" + f.group() + "/categories";
    }

    /** As {@link #groupExpense}, in the group's own category {@code groupCategoryId}. */
    private static String groupExpenseIn(UUID groupCategoryId, UUID paidBy, UUID member) {
        return """
                {"amount": {"amountMinor": 1000, "currency": "EUR"}, "occurredOn": "%s", "description": "Museum", "groupCategoryId": "%s",
                 "paidBy": "%s", "split": {"method": "EQUALLY", "members": [{"userId": "%s"}]}}""".formatted(today(), groupCategoryId, paidBy, member);
    }

    /** An expense that {@code owner} paid for themselves in {@code groupId}, recorded through the API. */
    private UUID expenseIn(Person owner, UUID groupId) {
        return idOf(post("/v1/groups/" + groupId + "/expenses", owner.id(), groupExpense(owner.id(), owner.id())));
    }

    /**
     * A settlement from {@code owner} to someone who joins {@code groupId} for it, recorded through the
     * API: a settlement needs two members.
     */
    private UUID settlementIn(Person owner, UUID groupId) {
        UUID payee = signedInUser("Payee");
        addMember(
                groupId,
                ledger.findLedger(LedgerOwner.group(groupId)).orElseThrow().id(),
                payee);
        return idOf(post("/v1/groups/" + groupId + "/settlements", owner.id(), settlement(owner.id(), payee)));
    }

    private MvcTestResult reverseSettlement(Fixture f, Person by, String replacement) {
        return post(
                settlements(f) + "/" + f.groupSettlement() + "/reverse",
                by.id(),
                "{\"replacement\": " + replacement + "}");
    }

    private static String settlements(Fixture f) {
        return "/v1/groups/" + f.group() + "/settlements";
    }

    /** 4.00 that {@code from} paid {@code to}. */
    private static String settlement(UUID from, UUID to) {
        return """
                {"amount": {"amountMinor": 400, "currency": "EUR"}, "occurredOn": "%s", "from": "%s", "to": "%s"}""".formatted(today(), from, to);
    }

    private MvcTestResult reverseGroupExpense(Fixture f, Person by, String replacement) {
        return post(
                expenses(f) + "/" + f.groupExpense() + "/reverse", by.id(), "{\"replacement\": " + replacement + "}");
    }

    private static String expenses(Fixture f) {
        return "/v1/groups/" + f.group() + "/expenses";
    }

    /** 10.00 paid by {@code paidBy}, all of it {@code member}'s. */
    private static String groupExpense(UUID paidBy, UUID member) {
        return """
                {"amount": {"amountMinor": 1000, "currency": "EUR"}, "occurredOn": "%s", "description": "Dinner", "category": "food",
                 "paidBy": "%s", "split": {"method": "EQUALLY", "members": [{"userId": "%s"}]}}""".formatted(today(), paidBy, member);
    }

    /** A user with a personal ledger, two accounts, an expense category, one expense and a group. */
    private Person person(String name) {
        UUID id = signedInUser(name);
        UUID account = idOf(post("/v1/accounts", id, """
                {"name": "Checking", "type": "CHECKING", "currency": "EUR",
                 "openingBalance": {"amountMinor": 100000, "currency": "EUR"}}"""));
        UUID otherAccount = idOf(post("/v1/accounts", id, """
                {"name": "Savings", "type": "SAVINGS", "currency": "EUR"}"""));
        String categories =
                new String(get("/v1/categories", id).getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        List<String> expenseCategories = JsonPath.read(categories, "$.items[?(@.kind == 'EXPENSE')].id");
        UUID category = UUID.fromString(expenseCategories.getFirst());
        UUID transaction = idOf(post("/v1/transactions", id, expense(category, account)));
        UUID group = idOf(post("/v1/groups", id, """
                {"name": "Own"}"""));
        UUID rule = idOf(post("/v1/recurring-rules", id, recurringExpense(category, account)));
        UUID transferRule = idOf(post("/v1/recurring-rules", id, recurringTransfer(account, otherAccount)));
        UUID statement = idOf(upload(account, id));
        assertThat(put("/v1/imports/" + statement + "/mapping", id, IMPORT_MAPPING))
                .hasStatusOk();
        return new Person(id, account, otherAccount, category, transaction, group, rule, transferRule, statement);
    }

    private UUID signedInUser(String name) {
        UUID userId = jdbc.sql("INSERT INTO users (email, name) VALUES (:email, :name) RETURNING id")
                .param("email", "cross-tenant-" + UUID.randomUUID() + "@example.com")
                .param("name", name)
                .query(UUID.class)
                .single();
        transactions.executeWithoutResult(status -> events.publishEvent(new UserSignedIn(userId)));
        return userId;
    }

    /** What accepting an invite will do (#87): a member account, and the member's row. */
    private void addMember(UUID groupId, UUID groupLedger, UUID userId) {
        transactions.executeWithoutResult(status -> {
            Account account =
                    ledger.openAccount(new NewAccount(groupLedger, AccountKind.GROUP_MEMBER, null, "Member", EUR));
            jdbc.sql("INSERT INTO group_members (group_id, user_id, account_id) VALUES (:group, :user, :account)")
                    .param("group", groupId)
                    .param("user", userId)
                    .param("account", account.id())
                    .update();
        });
    }

    private UUID memberAccount(UUID groupId, UUID userId) {
        return jdbc.sql("SELECT account_id FROM group_members WHERE group_id = :group AND user_id = :user")
                .param("group", groupId)
                .param("user", userId)
                .query(UUID.class)
                .single();
    }

    private MvcTestResult reverse(Person by, String replacement) {
        return post(
                "/v1/transactions/" + by.transaction() + "/reverse", by.id(), "{\"replacement\": " + replacement + "}");
    }

    private static String mirror(UUID categoryId, UUID accountId) {
        return """
                {"categoryId": "%s", "accountId": "%s"}""".formatted(categoryId, accountId);
    }

    private static String expense(UUID categoryId, UUID accountId) {
        return """
                {"type": "EXPENSE", "amount": {"amountMinor": 1250, "currency": "EUR"}, "occurredOn": "%s",
                 "description": "Lunch", "categoryId": "%s", "accountId": "%s"}""".formatted(today(), categoryId, accountId);
    }

    /**
     * An invented invoice of 12.50, an expense. Each has a document id of its own, so that no request
     * is refused as a receipt recorded already instead of for the id it tries.
     */
    private static String receipt(UUID accountId, UUID categoryId) {
        String code = "A:500000000*D:FT*E:N*F:20261216*G:FT "
                + UUID.randomUUID().toString().substring(0, 8) + "*H:0*N:2.34*O:12.50";
        return """
                {"qrCode": "%s", "accountId": "%s", "categoryId": "%s", "description": "Corner shop"}""".formatted(code, accountId, categoryId);
    }

    /** A weekly expense from next week on, so making one records nothing yet. */
    private static String recurringExpense(UUID categoryId, UUID accountId) {
        return """
                {"type": "EXPENSE", "amount": {"amountMinor": 1399, "currency": "EUR"}, "description": "Streaming",
                 "categoryId": "%s", "accountId": "%s", "frequency": "WEEKLY", "startsOn": "%s"}""".formatted(categoryId, accountId, today().plusWeeks(1));
    }

    private static String recurringTransfer(UUID fromAccountId, UUID toAccountId) {
        return """
                {"type": "TRANSFER", "amount": {"amountMinor": 20000, "currency": "EUR"}, "description": "Savings",
                 "fromAccountId": "%s", "toAccountId": "%s", "frequency": "MONTHLY", "startsOn": "%s"}""".formatted(fromAccountId, toAccountId, today().plusWeeks(1));
    }

    private static String transfer(UUID fromAccountId, UUID toAccountId) {
        return """
                {"type": "TRANSFER", "amount": {"amountMinor": 5000, "currency": "EUR"}, "occurredOn": "%s",
                 "description": "Savings", "fromAccountId": "%s", "toAccountId": "%s"}""".formatted(today(), fromAccountId, toAccountId);
    }

    private static LocalDate today() {
        return LocalDate.now(LISBON);
    }

    private static UUID idOf(MvcTestResult result) {
        assertThat(result.getResponse().getStatus())
                .as("setting up the fixture")
                .isEqualTo(201);
        String id =
                JsonPath.read(new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8), "$.id");
        return UUID.fromString(id);
    }

    /**
     * With {@code csrf()} because of the export: a GET needs no token, but without it the export
     * creates a session ({@link CsrfTokenRepositoryRestorer}).
     */
    private MvcTestResult get(String uri, UUID userId) {
        return mvc.get().uri(uri).with(user(userId.toString())).with(csrf()).exchange();
    }

    /** An invented statement of one row, into {@code accountId}. */
    private MvcTestResult upload(UUID accountId, UUID userId) {
        return mvc.post()
                .uri("/v1/imports?accountId=" + accountId)
                .with(user(userId.toString()))
                .with(csrf())
                .contentType("text/csv")
                .content("Date;Description;Amount\n05-11-2026;Bakery;-1,20\n")
                .exchange();
    }

    /** Confirms the statement's one row, on line 2, with a category or another account. */
    private MvcTestResult confirm(UUID importId, Person by, String property, UUID id) {
        return post("/v1/imports/" + importId + "/confirm", by.id(), """
                {"rows": [{"line": 2, "%s": "%s"}]}""".formatted(property, id));
    }

    /** Every POST gets a new {@code Idempotency-Key}; endpoints that take none ignore it. */
    private MvcTestResult post(String uri, UUID userId, @Nullable String body) {
        var request = mvc.post()
                .uri(uri)
                .with(user(userId.toString()))
                .with(csrf())
                .header("Idempotency-Key", UUID.randomUUID().toString());
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return request.exchange();
    }

    /** With an {@code Idempotency-Key} too, which turning a group's mirror off takes. */
    private MvcTestResult delete(String uri, UUID userId) {
        return mvc.delete()
                .uri(uri)
                .with(user(userId.toString()))
                .with(csrf())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .exchange();
    }

    private MvcTestResult put(String uri, UUID userId, String body) {
        return mvc.put()
                .uri(uri)
                .with(user(userId.toString()))
                .with(csrf())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    /** With an {@code Idempotency-Key} too, which changing a recurring rule takes; the other PATCHes ignore it. */
    private MvcTestResult patch(String uri, UUID userId, String body) {
        return mvc.patch()
                .uri(uri)
                .with(user(userId.toString()))
                .with(csrf())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }
}
