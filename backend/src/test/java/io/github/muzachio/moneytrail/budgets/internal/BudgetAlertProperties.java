package io.github.muzachio.moneytrail.budgets.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.muzachio.moneytrail.PostgresIntegrationTest;
import io.github.muzachio.moneytrail.identity.UserSignedIn;
import io.github.muzachio.moneytrail.ledger.AccountKind;
import io.github.muzachio.moneytrail.ledger.LedgerOwner;
import io.github.muzachio.moneytrail.ledger.LedgerService;
import io.github.muzachio.moneytrail.ledger.NewAccount;
import io.github.muzachio.moneytrail.ledger.NewJournalEntry;
import io.github.muzachio.moneytrail.ledger.Posting;
import io.github.muzachio.moneytrail.notifications.Notification;
import io.github.muzachio.moneytrail.personal.PersonalLedgerQueries;
import io.github.muzachio.moneytrail.personal.TransactionRecorded;
import io.github.muzachio.moneytrail.personal.TransactionReversed;
import io.github.muzachio.moneytrail.personal.TransactionType;
import io.github.muzachio.moneytrail.reports.SpendingQueries;
import io.github.muzachio.moneytrail.shared.Money;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Currency;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tuple;
import net.jqwik.api.lifecycle.BeforeProperty;
import net.jqwik.api.lifecycle.BeforeTry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestContextManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * ADR-0020's promise, against a real Postgres: whatever expenses, edits and reversals a month has, and
 * with each event delivered once or twice, late and in any order (as at-least-once delivery after a
 * failure can), each threshold of a budget sends at most one alert, and one that was reached when an
 * event came is never forgotten.
 *
 * <p>The entries are posted straight to the ledger, the way {@code personal} posts them, and the events
 * handed to the listener as the outbox would; {@link BudgetsModuleTests} has the outbox. No class-level
 * annotations: see GroupExpensesProperties.
 */
class BudgetAlertProperties extends PostgresIntegrationTest {

    private static final Currency EUR = Currency.getInstance("EUR");
    private static final Money LIMIT = new Money(10000, EUR);

    /** An expense: in the budgeted category or another, in the month in progress or the one before. */
    record Plan(long amount, boolean budgeted, boolean thisMonth) {

        long counted() {
            return budgeted && thisMonth ? amount : 0;
        }
    }

    sealed interface Step {}

    record Add(Plan plan) implements Step {}

    /** {@code target}: which expense in effect, counted round them. */
    record Edit(int target, Plan plan) implements Step {}

    record Reverse(int target) implements Step {}

    record InEffect(UUID id, Plan plan) {}

    @Autowired
    private BudgetStore store;

    @Autowired
    private SpendingQueries spending;

    @Autowired
    private PersonalLedgerQueries personalLedgers;

    @Autowired
    private LedgerService ledger;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcClient jdbc;

    private final YearMonth month = Budgets.currentMonth();
    private final List<Integer> sent = new ArrayList<>();
    private BudgetAlertListener listener;
    private UUID ana;
    private UUID ledgerId;
    private UUID checking;
    private UUID food;
    private UUID leisure;

    @BeforeProperty
    void injectSpringBeans() throws Exception {
        new TestContextManager(getClass()).prepareTestInstance(this);
        listener = new BudgetAlertListener(new BudgetAlerts(
                store, spending, personalLedgers, (userId, notification) -> sent.add(percentOf(notification))));
    }

    @BeforeTry
    void anasBudgetForFood() {
        sent.clear();
        ana = jdbc.sql("INSERT INTO users (email, name) VALUES (:email, 'Ana') RETURNING id")
                .param("email", "budget-properties-" + UUID.randomUUID() + "@example.com")
                .query(UUID.class)
                .single();
        transactions.executeWithoutResult(status -> events.publishEvent(new UserSignedIn(ana)));
        ledgerId = ledger.findLedger(LedgerOwner.user(ana)).orElseThrow().id();
        checking = ledger.openAccount(new NewAccount(ledgerId, AccountKind.ASSET, "CHECKING", "Checking", EUR))
                .id();
        food = category("food");
        leisure = category("leisure");
        store.setFrom(ana, food, month.minusMonths(1), LIMIT.minor());
    }

    @Property(tries = 40)
    void eachThresholdSendsAtMostOneAlertWhateverTheOrder(
            @ForAll("steps") List<Step> steps, @ForAll("seeds") long deliverySeed) {
        Random random = new Random(deliverySeed);
        List<InEffect> inEffect = new ArrayList<>();
        List<Object> waiting = new ArrayList<>();
        TreeSet<Integer> reached = new TreeSet<>();
        for (Step step : steps) {
            for (Object event : apply(step, inEffect)) {
                waiting.add(event);
                if (random.nextBoolean()) {
                    waiting.add(event);
                }
            }
            Collections.shuffle(waiting, random);
            deliver(waiting, random.nextInt(waiting.size() + 1), inEffect, reached);
        }
        deliver(waiting, waiting.size(), inEffect, reached);

        assertThat(sent).as("each threshold at most once").doesNotHaveDuplicates();
        assertThat(alerts()).as("the ones reached when an event came").containsExactlyElementsOf(reached);
        assertThat(sent).isSubsetOf(reached);
        if (!reached.isEmpty()) {
            // The highest is always sent; 80% may be left out, when 100% was reached with it.
            assertThat(sent).last().isEqualTo(reached.last());
        }
    }

    /** Records the step in the ledger and returns the events personal would publish for it. */
    private List<Object> apply(Step step, List<InEffect> inEffect) {
        return switch (step) {
            case Add(Plan plan) -> {
                UUID id = ledger.post(entryOf(plan)).id();
                inEffect.add(new InEffect(id, plan));
                yield List.of(recorded(id, plan));
            }
            case Edit(int target, Plan plan) -> {
                if (inEffect.isEmpty()) {
                    yield List.of();
                }
                int index = target % inEffect.size();
                InEffect old = inEffect.get(index);
                UUID id = ledger.replace(old.id(), entryOf(plan)).id();
                inEffect.set(index, new InEffect(id, plan));
                yield List.of(reversed(old), recorded(id, plan));
            }
            case Reverse(int target) -> {
                if (inEffect.isEmpty()) {
                    yield List.of();
                }
                InEffect old = inEffect.remove(target % inEffect.size());
                ledger.reverse(old.id(), ana);
                yield List.of(reversed(old));
            }
        };
    }

    /** Delivers the first events, noting what the month had reached by then if they are about the budget. */
    private void deliver(List<Object> waiting, int count, List<InEffect> inEffect, Set<Integer> reached) {
        long spent =
                inEffect.stream().mapToLong(expense -> expense.plan().counted()).sum();
        List<Object> delivered = waiting.subList(0, count);
        for (Object event : delivered) {
            transactions.executeWithoutResult(status -> {
                switch (event) {
                    case TransactionRecorded recorded -> listener.on(recorded);
                    case TransactionReversed reversed -> listener.on(reversed);
                    default -> throw new IllegalStateException("Unexpected " + event);
                }
            });
            if (isAboutTheBudget(event)) {
                for (int percent : new int[] {80, 100}) {
                    if (spent * 100 >= LIMIT.minor() * percent) {
                        reached.add(percent);
                    }
                }
            }
        }
        delivered.clear();
    }

    private boolean isAboutTheBudget(Object event) {
        return switch (event) {
            case TransactionRecorded recorded ->
                food.equals(recorded.categoryId())
                        && YearMonth.from(recorded.occurredOn()).equals(month);
            case TransactionReversed reversed ->
                food.equals(reversed.categoryId())
                        && YearMonth.from(reversed.occurredOn()).equals(month);
            default -> false;
        };
    }

    private NewJournalEntry entryOf(Plan plan) {
        Money amount = new Money(plan.amount(), EUR);
        return new NewJournalEntry(
                ledgerId,
                dayOf(plan),
                "Spent",
                ana,
                List.of(new Posting(categoryOf(plan), amount), new Posting(checking, amount.negate())));
    }

    private TransactionRecorded recorded(UUID id, Plan plan) {
        return new TransactionRecorded(
                ana, id, TransactionType.EXPENSE, categoryOf(plan), new Money(plan.amount(), EUR), dayOf(plan));
    }

    private TransactionReversed reversed(InEffect old) {
        Plan plan = old.plan();
        return new TransactionReversed(
                ana, old.id(), TransactionType.EXPENSE, categoryOf(plan), new Money(plan.amount(), EUR), dayOf(plan));
    }

    private UUID categoryOf(Plan plan) {
        return plan.budgeted() ? food : leisure;
    }

    private LocalDate dayOf(Plan plan) {
        return plan.thisMonth() ? month.atDay(1) : month.minusMonths(1).atEndOfMonth();
    }

    private UUID category(String key) {
        return ledger.accounts(ledgerId).stream()
                .filter(account -> account.kind() == AccountKind.EXPENSE && key.equals(account.subtype()))
                .findFirst()
                .orElseThrow()
                .id();
    }

    private List<Integer> alerts() {
        return jdbc.sql("SELECT threshold FROM budget_alerts WHERE user_id = :userId ORDER BY threshold")
                .param("userId", ana)
                .query((row, rowNumber) -> row.getInt("threshold"))
                .list();
    }

    private static int percentOf(Notification notification) {
        String topic = notification.topic();
        return Integer.parseInt(topic.substring(topic.lastIndexOf('/') + 1));
    }

    @Provide
    Arbitrary<List<Step>> steps() {
        // Mostly this month's budget, a third of its limit on average, so that most tries reach 80%.
        Arbitrary<Plan> plans = Combinators.combine(
                        Arbitraries.longs().between(1, 7000),
                        Arbitraries.frequency(Tuple.of(4, true), Tuple.of(1, false)),
                        Arbitraries.frequency(Tuple.of(4, true), Tuple.of(1, false)))
                .as(Plan::new);
        Arbitrary<Integer> targets = Arbitraries.integers().between(0, 20);
        Arbitrary<Step> adds = plans.map(Add::new);
        Arbitrary<Step> edits = Combinators.combine(targets, plans).as(Edit::new);
        Arbitrary<Step> reversals = targets.map(Reverse::new);
        return Arbitraries.frequencyOf(Tuple.of(3, adds), Tuple.of(2, edits), Tuple.of(2, reversals))
                .list()
                .ofMinSize(1)
                .ofMaxSize(12);
    }

    @Provide
    Arbitrary<Long> seeds() {
        return Arbitraries.longs();
    }
}
