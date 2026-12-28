package io.github.muzachio.moneytrail.personal.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.when;

import io.github.muzachio.moneytrail.PostgresTestcontainersConfiguration;
import io.github.muzachio.moneytrail.groups.ExpenseCategory;
import io.github.muzachio.moneytrail.groups.GroupMembership;
import io.github.muzachio.moneytrail.groups.GroupMembership.MemberAccount;
import io.github.muzachio.moneytrail.groups.KnownExpenseCategory;
import io.github.muzachio.moneytrail.ledger.Account;
import io.github.muzachio.moneytrail.ledger.AccountKind;
import io.github.muzachio.moneytrail.ledger.JournalEntry;
import io.github.muzachio.moneytrail.ledger.LedgerOwner;
import io.github.muzachio.moneytrail.ledger.LedgerService;
import io.github.muzachio.moneytrail.ledger.NewAccount;
import io.github.muzachio.moneytrail.ledger.NewJournalEntry;
import io.github.muzachio.moneytrail.ledger.Posting;
import io.github.muzachio.moneytrail.personal.NewTransaction;
import io.github.muzachio.moneytrail.personal.PersonalTransactions;
import io.github.muzachio.moneytrail.personal.TransactionOrigin;
import io.github.muzachio.moneytrail.personal.TransactionRecorded;
import io.github.muzachio.moneytrail.personal.TransactionReversed;
import io.github.muzachio.moneytrail.personal.TransactionType;
import io.github.muzachio.moneytrail.personal.TransactionsRefusedException;
import io.github.muzachio.moneytrail.personal.internal.GroupMirrorStore.EntryType;
import io.github.muzachio.moneytrail.shared.DomainException;
import io.github.muzachio.moneytrail.shared.Money;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.modulith.test.Scenario;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Every path that changes a personal transaction publishes {@link TransactionRecorded} or {@link
 * TransactionReversed} in its transaction (#137, ADR-0018): a new transaction, an edit, a reversal, an
 * automated transaction, an account change and each entry of a group's mirror. A new write path
 * belongs here too, so one that forgets its events fails.
 *
 * <p>The module runs with the ledger, which it posts to. The groups module does not run: the test
 * makes the group's rows and ledger itself and calls the mirror as its listener does, in the test's
 * thread, where the {@link Scenario} sees the events.
 */
@ApplicationModuleTest(extraIncludes = "ledger")
@Import(PostgresTestcontainersConfiguration.class)
class PersonalModuleTests {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 10);
    private static final ExpenseCategory FOOD = ExpenseCategory.known(KnownExpenseCategory.FOOD);
    private static final Duration NOTHING_ARRIVES = Duration.ofMillis(500);

    /** The groups module's API: the mirror asks it for the member's account in the group. */
    @MockitoBean
    private GroupMembership membership;

    @Autowired
    private Transactions transactions;

    @Autowired
    private PersonalTransactions automated;

    @Autowired
    private UserAccounts accounts;

    @Autowired
    private GroupMirrors mirrors;

    @Autowired
    private GroupMirrorStore mirrorStore;

    @Autowired
    private PersonalLedgers personalLedgers;

    @Autowired
    private LedgerService ledger;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private JdbcClient jdbc;

    private UUID ana;
    private UUID checking;
    private UUID savings;
    private UUID food;
    private UUID transport;
    private UUID salary;

    @BeforeEach
    void anaWithTwoAccounts() {
        ana = newUser("Ana");
        checking = accounts.create(ana, UserAccount.Type.CHECKING, "Checking", PersonalLedgers.CURRENCY, null)
                .id();
        savings = accounts.create(ana, UserAccount.Type.SAVINGS, "Savings", PersonalLedgers.CURRENCY, null)
                .id();
        food = category(DefaultCategory.FOOD);
        transport = category(DefaultCategory.TRANSPORT);
        salary = category(DefaultCategory.SALARY);
    }

    @Test
    void aNewTransactionIsRecorded(Scenario scenario) {
        scenario.stimulate(() -> transactions.record(ana, lunch(1250)))
                .andWaitForEventOfType(TransactionRecorded.class)
                .toArriveAndVerify((event, recorded) -> assertThat(event)
                        .isEqualTo(new TransactionRecorded(
                                ana, recorded.id(), TransactionType.EXPENSE, food, eur(1250), DAY)));
    }

    @Test
    void anIncomeCarriesItsCategory(Scenario scenario) {
        scenario.stimulate(() -> transactions.record(
                        ana, new Movement.Income(salary, checking, eur(200000), DAY, "December salary")))
                .andWaitForEventOfType(TransactionRecorded.class)
                .toArriveAndVerify((event, recorded) -> assertThat(event)
                        .isEqualTo(new TransactionRecorded(
                                ana, recorded.id(), TransactionType.INCOME, salary, eur(200000), DAY)));
    }

    @Test
    void aTransferHasNoCategory(Scenario scenario) {
        scenario.stimulate(() -> transactions.record(
                        ana, new Movement.Transfer(checking, savings, eur(5000), DAY, "To savings")))
                .andWaitForEventOfType(TransactionRecorded.class)
                .toArriveAndVerify((event, recorded) -> assertThat(event)
                        .isEqualTo(new TransactionRecorded(
                                ana, recorded.id(), TransactionType.TRANSFER, null, eur(5000), DAY)));
    }

    /** What was taken back is the version replaced: its category, amount and day, not the correction's. */
    @Test
    void anEditReversesTheVersionItReplaces(Scenario scenario) {
        UserTransaction original = transactions.record(ana, lunch(1250));

        scenario.stimulate(() -> transactions.reverse(ana, original.id(), taxi(1500)))
                .andWaitForEventOfType(TransactionReversed.class)
                .toArriveAndVerify(event -> assertThat(event)
                        .isEqualTo(new TransactionReversed(
                                ana, original.id(), TransactionType.EXPENSE, food, eur(1250), DAY)));
    }

    @Test
    void anEditRecordsTheCorrection(Scenario scenario) {
        UserTransaction original = transactions.record(ana, lunch(1250));

        scenario.stimulate(() -> transactions.reverse(ana, original.id(), taxi(1500)))
                .andWaitForEventOfType(TransactionRecorded.class)
                .matching(event -> !event.transactionId().equals(original.id()))
                .toArriveAndVerify((event, correction) -> assertThat(event)
                        .isEqualTo(new TransactionRecorded(
                                ana,
                                correction.transaction().id(),
                                TransactionType.EXPENSE,
                                transport,
                                eur(1500),
                                DAY.plusDays(1))));
    }

    @Test
    void aReversalTakesTheTransactionBack(Scenario scenario) {
        UserTransaction original = transactions.record(ana, lunch(1250));

        scenario.stimulate(() -> transactions.reverse(ana, original.id(), null))
                .andWaitForEventOfType(TransactionReversed.class)
                .toArriveAndVerify(event -> assertThat(event)
                        .isEqualTo(new TransactionReversed(
                                ana, original.id(), TransactionType.EXPENSE, food, eur(1250), DAY)));
    }

    @Test
    void anAutomatedTransactionIsRecordedWithItsOrigin(Scenario scenario) {
        TransactionOrigin receipt = new TransactionOrigin(TransactionOrigin.Kind.RECEIPT, UUID.randomUUID());

        scenario.stimulate(() -> automated.record(
                        ana, new NewTransaction.Expense(food, checking, eur(830), DAY, "Groceries"), receipt))
                .andWaitForEventOfType(TransactionRecorded.class)
                .toArriveAndVerify((event, id) -> {
                    assertThat(event)
                            .isEqualTo(new TransactionRecorded(ana, id, TransactionType.EXPENSE, food, eur(830), DAY));
                    assertThat(transactions.find(ana, id).transaction().origin())
                            .isEqualTo(receipt);
                });
    }

    @Test
    void anEditOfAnAutomatedTransactionKeepsItsOrigin(Scenario scenario) {
        TransactionOrigin rule = new TransactionOrigin(TransactionOrigin.Kind.RECURRING_RULE, UUID.randomUUID());
        UUID original = Objects.requireNonNull(transaction.execute(status -> automated.record(
                ana, new NewTransaction.Transfer(checking, savings, eur(10000), DAY, "Monthly saving"), rule)));

        scenario.stimulate(() -> transactions.reverse(
                        ana, original, new Movement.Transfer(checking, savings, eur(12000), DAY, "Monthly saving")))
                .andWaitForEventOfType(TransactionRecorded.class)
                .matching(event -> !event.transactionId().equals(original))
                .toArriveAndVerify((event, correction) -> {
                    assertThat(event.amount()).isEqualTo(eur(12000));
                    assertThat(correction.transaction().origin()).isEqualTo(rule);
                    assertThat(transactions.find(ana, original).transaction().origin())
                            .as("the version replaced keeps it too")
                            .isEqualTo(rule);
                });
    }

    /** The caller writes its own row in the same transaction, so there must be one. */
    @Test
    void anAutomatedTransactionRefusesToRunOutsideATransaction() {
        TransactionOrigin anImport = new TransactionOrigin(TransactionOrigin.Kind.IMPORT, UUID.randomUUID());

        assertThatThrownBy(() -> automated.record(
                        ana, new NewTransaction.Expense(food, checking, eur(830), DAY, "Groceries"), anImport))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(entriesOf(ana)).isZero();
    }

    /** The same checks and codes as {@code POST /v1/transactions}, which the caller's endpoint answers. */
    @Test
    void anAutomatedTransactionIsRefusedWithThePersonalCodes() {
        TransactionOrigin anImport = new TransactionOrigin(TransactionOrigin.Kind.IMPORT, UUID.randomUUID());
        ledger.archiveAccount(transport);
        UUID someoneElses = category(newUser("Bea"), DefaultCategory.FOOD);

        assertThat(refusal(new NewTransaction.Expense(transport, checking, eur(100), DAY, "Bus"), anImport))
                .isEqualTo("category_archived");
        assertThat(refusal(new NewTransaction.Expense(someoneElses, checking, eur(100), DAY, "Bus"), anImport))
                .isEqualTo("category_not_found");
        assertThat(refusal(new NewTransaction.Income(food, checking, eur(100), DAY, "Bus"), anImport))
                .isEqualTo("category_kind_mismatch");
        assertThat(refusal(new NewTransaction.Transfer(checking, checking, eur(100), DAY, "Bus"), anImport))
                .isEqualTo("bad_request");
        assertThat(refusal(new NewTransaction.Expense(food, checking, eur(0), DAY, "Bus"), anImport))
                .isEqualTo("bad_request");
        assertThat(refusal(new NewTransaction.Expense(food, checking, eur(100), DAY, " "), anImport))
                .isEqualTo("bad_request");
        assertThat(entriesOf(ana)).isZero();
    }

    @Test
    void severalAutomatedTransactionsAreRecordedInOrderWithTheirOrigin() {
        TransactionOrigin anImport = new TransactionOrigin(TransactionOrigin.Kind.IMPORT, UUID.randomUUID());

        List<UUID> recorded = Objects.requireNonNull(transaction.execute(status -> automated.recordAll(
                ana,
                List.of(
                        new NewTransaction.Expense(food, checking, eur(830), DAY, "Groceries"),
                        new NewTransaction.Income(salary, checking, eur(200000), DAY, "Salary")),
                anImport)));

        assertThat(recorded)
                .extracting(id -> transactions.find(ana, id).transaction())
                .extracting(UserTransaction::description, UserTransaction::origin)
                .containsExactly(tuple("Groceries", anImport), tuple("Salary", anImport));
    }

    /** The second is refused, before or while it becomes a movement, so the first is not there either. */
    @Test
    void severalAutomatedTransactionsAreRecordedAllOrNone() {
        TransactionOrigin anImport = new TransactionOrigin(TransactionOrigin.Kind.IMPORT, UUID.randomUUID());
        ledger.archiveAccount(transport);
        NewTransaction fine = new NewTransaction.Expense(food, checking, eur(830), DAY, "Groceries");

        Map.of(
                        new NewTransaction.Expense(transport, checking, eur(100), DAY, "Bus"),
                        "category_archived",
                        new NewTransaction.Transfer(checking, checking, eur(100), DAY, "To itself"),
                        "bad_request")
                .forEach((refused, code) -> assertThatThrownBy(() -> transaction.executeWithoutResult(
                                status -> automated.recordAll(ana, List.of(fine, refused), anImport)))
                        .isInstanceOfSatisfying(TransactionsRefusedException.class, refusal -> {
                            assertThat(refusal.index()).isEqualTo(1);
                            assertThat(refusal.code()).isEqualTo(code);
                        }));
        assertThat(entriesOf(ana)).isZero();
    }

    /**
     * Locked one transaction after another, the account would be held here while the category is waited
     * for, and an expense recorded meanwhile, which locks the category first, would deadlock with it.
     */
    @Test
    void severalAutomatedTransactionsLockEveryAccountBeforeTheFirst() throws Exception {
        TransactionOrigin anImport = new TransactionOrigin(TransactionOrigin.Kind.IMPORT, UUID.randomUUID());
        List<UUID> inOrder = Stream.of(food, checking)
                .sorted(Comparator.comparing(UUID::toString))
                .toList();
        assertThat(inOrder).as("the category is locked first").containsExactly(food, checking);

        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<List<UUID>> recording = Objects.requireNonNull(transaction.execute(status -> {
                lockBalance(food, "");
                Future<List<UUID>> started =
                        executor.submit(() -> Objects.requireNonNull(transaction.execute(own -> automated.recordAll(
                                ana,
                                List.of(
                                        new NewTransaction.Transfer(checking, savings, eur(100), DAY, "First"),
                                        new NewTransaction.Expense(food, checking, eur(830), DAY, "Second")),
                                anImport))));
                await().atMost(Duration.ofSeconds(10)).until(this::someoneWaitsForALock);
                // Fails at once if the other transaction holds it.
                lockBalance(checking, " NOWAIT");
                return started;
            }));
            assertThat(recording.get(10, TimeUnit.SECONDS)).hasSize(2);
        }
    }

    private void lockBalance(UUID accountId, String wait) {
        jdbc.sql("SELECT account_id FROM account_balances WHERE account_id = :id FOR UPDATE" + wait)
                .param("id", accountId)
                .query(UUID.class)
                .single();
    }

    private boolean someoneWaitsForALock() {
        return jdbc.sql("""
                        SELECT count(*) > 0 FROM pg_stat_activity
                        WHERE datname = current_database() AND wait_event_type = 'Lock'""").query(Boolean.class).single();
    }

    /**
     * A check runs the same checks and records nothing, for a recurring rule saved before its first
     * occurrence; a paused rule may keep an archived account or category it already had.
     */
    @Test
    void aCheckRecordsNothingAndRefusesWithThePersonalCodes(Scenario scenario) {
        ledger.archiveAccount(transport);
        NewTransaction bus = new NewTransaction.Expense(transport, checking, eur(100), DAY, "Bus");

        assertThat(checkRefusal(bus, Set.of())).isEqualTo("category_archived");
        assertThat(checkRefusal(new NewTransaction.Income(food, checking, eur(100), DAY, "Bus"), Set.of(food)))
                .isEqualTo("category_kind_mismatch");
        assertThat(checkRefusal(
                        new NewTransaction.Expense(food, UUID.randomUUID(), eur(100), DAY, "Bus"), Set.of(transport)))
                .isEqualTo("account_not_found");
        scenario.stimulate(() -> transaction.executeWithoutResult(status -> {
                    automated.check(ana, bus, Set.of(transport));
                    automated.check(ana, new NewTransaction.Expense(food, checking, eur(1250), DAY, "Lunch"), Set.of());
                }))
                .andWaitAtMost(NOTHING_ARRIVES)
                .andWaitForEventOfType(TransactionRecorded.class)
                .notToArrive();
        assertThat(entriesOf(ana)).isZero();
        assertThatThrownBy(() -> automated.check(ana, bus, Set.of(transport)))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private String checkRefusal(NewTransaction refused, Set<UUID> mayBeArchived) {
        try {
            transaction.executeWithoutResult(status -> automated.check(ana, refused, mayBeArchived));
        } catch (DomainException e) {
            return e.code();
        }
        throw new AssertionError("Not refused: " + refused);
    }

    /** An opening balance is money the person already had: not a transaction. */
    @Test
    void anOpeningBalanceIsNoTransaction(Scenario scenario) {
        scenario.stimulate(() ->
                        accounts.create(ana, UserAccount.Type.CASH, "Wallet", PersonalLedgers.CURRENCY, eur(4000)))
                .andWaitAtMost(NOTHING_ARRIVES)
                .andWaitForEventOfType(TransactionRecorded.class)
                .notToArrive();
    }

    @Test
    void aSharedExpenseIsRecordedAsTheMembersShare(Scenario scenario) {
        Group group = groupWithMirror();
        JournalEntry dinner = group.dinner(3000, 1500);

        scenario.stimulate(() -> mirrors.recorded(group.id, dinner.id(), EntryType.EXPENSE, FOOD, "Dinner"))
                .andWaitForEventOfType(TransactionRecorded.class)
                .toArriveAndVerify(event -> assertThat(event)
                        .isEqualTo(new TransactionRecorded(
                                ana, personalEntryOf(dinner), TransactionType.EXPENSE, food, eur(1500), DAY)));
    }

    @Test
    void aSettlementIsATransfer(Scenario scenario) {
        Group group = groupWithMirror();
        JournalEntry payment = group.payment(1500);

        scenario.stimulate(() -> mirrors.recorded(group.id, payment.id(), EntryType.SETTLEMENT, null, ""))
                .andWaitForEventOfType(TransactionRecorded.class)
                .toArriveAndVerify(event -> assertThat(event)
                        .isEqualTo(new TransactionRecorded(
                                ana, personalEntryOf(payment), TransactionType.TRANSFER, null, eur(1500), DAY)));
    }

    @Test
    void anEditInTheGroupReversesTheShareItReplaces(Scenario scenario) {
        Group group = groupWithMirror();
        JournalEntry dinner = group.dinner(3000, 1500);
        mirrors.recorded(group.id, dinner.id(), EntryType.EXPENSE, FOOD, "Dinner");
        UUID share = personalEntryOf(dinner);
        JournalEntry edited = group.edit(dinner, 4000, 2000);

        scenario.stimulate(
                        () -> mirrors.corrected(group.id, dinner.id(), edited.id(), EntryType.EXPENSE, FOOD, "Dinner"))
                .andWaitForEventOfType(TransactionReversed.class)
                .toArriveAndVerify(event -> assertThat(event)
                        .isEqualTo(new TransactionReversed(ana, share, TransactionType.EXPENSE, food, eur(1500), DAY)));
    }

    @Test
    void anEditInTheGroupRecordsTheNewShare(Scenario scenario) {
        Group group = groupWithMirror();
        JournalEntry dinner = group.dinner(3000, 1500);
        mirrors.recorded(group.id, dinner.id(), EntryType.EXPENSE, FOOD, "Dinner");
        UUID share = personalEntryOf(dinner);
        JournalEntry edited = group.edit(dinner, 4000, 2000);

        scenario.stimulate(
                        () -> mirrors.corrected(group.id, dinner.id(), edited.id(), EntryType.EXPENSE, FOOD, "Dinner"))
                .andWaitForEventOfType(TransactionRecorded.class)
                .matching(event -> !event.transactionId().equals(share))
                .toArriveAndVerify(event -> assertThat(event)
                        .isEqualTo(new TransactionRecorded(
                                ana, personalEntryOf(edited), TransactionType.EXPENSE, food, eur(2000), DAY)));
    }

    @Test
    void aReversalInTheGroupTakesTheShareBack(Scenario scenario) {
        Group group = groupWithMirror();
        JournalEntry dinner = group.dinner(3000, 1500);
        mirrors.recorded(group.id, dinner.id(), EntryType.EXPENSE, FOOD, "Dinner");
        UUID share = personalEntryOf(dinner);
        group.reverse(dinner);

        scenario.stimulate(() -> mirrors.reversed(group.id, dinner.id(), EntryType.EXPENSE))
                .andWaitForEventOfType(TransactionReversed.class)
                .toArriveAndVerify(event -> assertThat(event)
                        .isEqualTo(new TransactionReversed(ana, share, TransactionType.EXPENSE, food, eur(1500), DAY)));
    }

    /** Changing the paying account of a share is an edit: the version replaced, then the correction. */
    @Test
    void anAccountChangeReversesTheShare(Scenario scenario) {
        Group group = groupWithMirror();
        JournalEntry dinner = group.dinner(3000, 1500);
        mirrors.recorded(group.id, dinner.id(), EntryType.EXPENSE, FOOD, "Dinner");
        UUID share = personalEntryOf(dinner);

        scenario.stimulate(() -> transactions.changeAccount(ana, share, savings))
                .andWaitForEventOfType(TransactionReversed.class)
                .toArriveAndVerify(event -> assertThat(event)
                        .isEqualTo(new TransactionReversed(ana, share, TransactionType.EXPENSE, food, eur(1500), DAY)));
    }

    @Test
    void anAccountChangeRecordsTheShareAgain(Scenario scenario) {
        Group group = groupWithMirror();
        JournalEntry dinner = group.dinner(3000, 1500);
        mirrors.recorded(group.id, dinner.id(), EntryType.EXPENSE, FOOD, "Dinner");
        UUID share = personalEntryOf(dinner);

        scenario.stimulate(() -> transactions.changeAccount(ana, share, savings))
                .andWaitForEventOfType(TransactionRecorded.class)
                .matching(event -> !event.transactionId().equals(share))
                .toArriveAndVerify((event, corrected) -> assertThat(event)
                        .isEqualTo(new TransactionRecorded(
                                ana, corrected.transaction().id(), TransactionType.EXPENSE, food, eur(1500), DAY)));
    }

    /** The balance the group's account opens with is in the opening balances, like an account's. */
    @Test
    void turningTheMirrorOnIsNoTransaction(Scenario scenario) {
        Group group = newGroup();
        group.dinner(3000, 1500);

        scenario.stimulate(() -> mirrors.turnOn(ana, group.id, food, checking))
                .andWaitAtMost(NOTHING_ARRIVES)
                .andWaitForEventOfType(TransactionRecorded.class)
                .notToArrive();
    }

    private String refusal(NewTransaction refused, TransactionOrigin origin) {
        try {
            transaction.executeWithoutResult(status -> automated.record(ana, refused, origin));
        } catch (DomainException e) {
            return e.code();
        }
        throw new AssertionError("Not refused: " + refused);
    }

    private Movement lunch(long minor) {
        return new Movement.Expense(food, checking, eur(minor), DAY, "Lunch");
    }

    private Movement taxi(long minor) {
        return new Movement.Expense(transport, checking, eur(minor), DAY.plusDays(1), "Taxi");
    }

    private UUID personalEntryOf(JournalEntry groupEntry) {
        return mirrorStore
                .handled(groupEntry.id(), ana)
                .map(GroupMirrorStore.Handled::personalEntryId)
                .orElseThrow();
    }

    private long entriesOf(UUID userId) {
        return jdbc.sql("SELECT count(*) FROM journal_entries WHERE ledger_id = :ledger")
                .param("ledger", personalLedgers.ledgerOf(userId))
                .query(Long.class)
                .single();
    }

    private UUID category(DefaultCategory category) {
        return category(ana, category);
    }

    private UUID category(UUID userId, DefaultCategory category) {
        return ledger.accounts(personalLedgers.ledgerOf(userId)).stream()
                .filter(account ->
                        account.kind() == category.kind() && category.key().equals(account.subtype()))
                .map(Account::id)
                .findFirst()
                .orElseThrow();
    }

    private static Money eur(long minor) {
        return new Money(minor, PersonalLedgers.CURRENCY);
    }

    private UUID newUser(String name) {
        return jdbc.sql("INSERT INTO users (email, name) VALUES (:email, :name) RETURNING id")
                .param("email", "personal-" + UUID.randomUUID() + "@example.com")
                .param("name", name)
                .query(UUID.class)
                .single();
    }

    private Group groupWithMirror() {
        Group group = newGroup();
        mirrors.turnOn(ana, group.id, food, checking);
        return group;
    }

    /**
     * What the groups module would make: a group with a ledger of its own and an account there for Ana
     * and for João, which the mocked membership reports as Ana's.
     */
    private Group newGroup() {
        UUID id = UUID.randomUUID();
        UUID groupLedger = ledger.openLedger(LedgerOwner.group(id)).id();
        jdbc.sql("""
                        INSERT INTO groups (id, name, currency, ledger_id, created_by)
                        VALUES (:id, 'Porto weekend', 'EUR', :ledger, :createdBy)""")
                .param("id", id)
                .param("ledger", groupLedger)
                .param("createdBy", ana)
                .update();
        UUID anasAccount = memberAccount(groupLedger, "Ana");
        UUID joaosAccount = memberAccount(groupLedger, "João");
        when(membership.memberAccount(id, ana))
                .thenReturn(new MemberAccount(anasAccount, "Porto weekend", PersonalLedgers.CURRENCY));
        return new Group(id, groupLedger, anasAccount, joaosAccount);
    }

    private UUID memberAccount(UUID groupLedger, String name) {
        return ledger.openAccount(
                        new NewAccount(groupLedger, AccountKind.GROUP_MEMBER, null, name, PersonalLedgers.CURRENCY))
                .id();
    }

    /** The group's entries as the groups module posts them (docs/architecture.md, "Groups"). */
    private final class Group {

        private final UUID id;
        private final UUID ledgerId;
        private final UUID anasAccount;
        private final UUID joaosAccount;

        private Group(UUID id, UUID ledgerId, UUID anasAccount, UUID joaosAccount) {
            this.id = id;
            this.ledgerId = ledgerId;
            this.anasAccount = anasAccount;
            this.joaosAccount = joaosAccount;
        }

        /** Ana paid {@code total}, of which {@code share} was hers and the rest João's. */
        JournalEntry dinner(long total, long share) {
            return ledger.post(dinnerEntry(total, share));
        }

        JournalEntry edit(JournalEntry dinner, long total, long share) {
            return ledger.replace(dinner.id(), dinnerEntry(total, share));
        }

        void reverse(JournalEntry entry) {
            ledger.reverse(entry.id(), ana);
        }

        /** Ana paid João {@code amount}. */
        JournalEntry payment(long amount) {
            return ledger.post(new NewJournalEntry(
                    ledgerId,
                    DAY,
                    "",
                    ana,
                    List.of(new Posting(anasAccount, eur(amount)), new Posting(joaosAccount, eur(-amount)))));
        }

        private NewJournalEntry dinnerEntry(long total, long share) {
            return new NewJournalEntry(
                    ledgerId,
                    DAY,
                    "Dinner",
                    ana,
                    List.of(
                            new Posting(anasAccount, eur(total)),
                            new Posting(anasAccount, eur(-share)),
                            new Posting(joaosAccount, eur(share - total))));
        }
    }
}
