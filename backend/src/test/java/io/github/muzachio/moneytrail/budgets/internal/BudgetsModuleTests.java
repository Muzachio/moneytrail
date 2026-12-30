package io.github.muzachio.moneytrail.budgets.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.muzachio.moneytrail.PostgresTestcontainersConfiguration;
import io.github.muzachio.moneytrail.notifications.Notification;
import io.github.muzachio.moneytrail.notifications.Notifications;
import io.github.muzachio.moneytrail.personal.PersonalLedgerQueries;
import io.github.muzachio.moneytrail.personal.TransactionRecorded;
import io.github.muzachio.moneytrail.personal.TransactionReversed;
import io.github.muzachio.moneytrail.personal.TransactionType;
import io.github.muzachio.moneytrail.personal.TranslatedName;
import io.github.muzachio.moneytrail.reports.SpendingQueries;
import io.github.muzachio.moneytrail.shared.Money;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.TextStyle;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.modulith.test.Scenario;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The budgets module on its own: the events of {@code personal}, through the outbox, become alerts.
 * What was spent is whatever the test says the reports answer, so the tests that need the real figure
 * are in {@link BudgetsApiTests} and {@link BudgetAlertProperties}.
 */
@ApplicationModuleTest
@Import(PostgresTestcontainersConfiguration.class)
class BudgetsModuleTests {

    private static final Currency EUR = Currency.getInstance("EUR");
    private static final YearMonth THIS_MONTH = Budgets.currentMonth();

    @MockitoBean
    private PersonalLedgerQueries personalLedgers;

    @MockitoBean
    private SpendingQueries spending;

    @MockitoBean
    private Notifications notifications;

    @Autowired
    private BudgetStore store;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ApplicationEventPublisher events;

    private UUID ana;
    private UUID food;

    @BeforeEach
    void anasBudgetOf300EurosForFood() {
        jdbc.sql("DELETE FROM event_publication").update();
        ana = jdbc.sql("INSERT INTO users (email, name) VALUES (:email, 'Ana') RETURNING id")
                .param("email", "budgets-" + UUID.randomUUID() + "@example.com")
                .query(UUID.class)
                .single();
        // The rows personal would make: a category is an account of the person's ledger.
        UUID ledger = jdbc.sql("INSERT INTO ledgers (owner_type, owner_id) VALUES ('USER', :id) RETURNING id")
                .param("id", ana)
                .query(UUID.class)
                .single();
        food = jdbc.sql("""
                        INSERT INTO accounts (ledger_id, kind, name, currency)
                        VALUES (:ledger, 'EXPENSE', 'Food', 'EUR') RETURNING id""").param("ledger", ledger).query(UUID.class).single();
        when(personalLedgers.ledgerOf(ana)).thenReturn(Optional.of(ledger));
        when(personalLedgers.currency()).thenReturn(EUR);
        when(personalLedgers.categoryName(ledger, food))
                .thenReturn(Optional.of(new TranslatedName("Food", "Alimentação")));
        store.setFrom(ana, food, THIS_MONTH, 30000L);
    }

    @Test
    void anExpenseThatReaches80PercentSendsOneAlertWithoutAnAmount(Scenario scenario) {
        spent(24000);

        scenario.publish(recorded(food, 1000, day()))
                .andWaitForStateChange(this::alerts, alerts -> !alerts.isEmpty())
                .andVerify(alerts -> assertThat(alerts).containsExactly(80));

        String month = THIS_MONTH.getMonth().getDisplayName(TextStyle.FULL, Locale.ENGLISH);
        Notification sent = sentTo(ana);
        assertThat(sent.topic()).isEqualTo("budget/" + food + "/" + THIS_MONTH + "/80");
        assertThat(sent.path()).isEqualTo("/budgets");
        assertThat(sent.english())
                .isEqualTo(new Notification.Text("Food", "Reached 80% of its budget for " + month + "."));
        assertThat(sent.portuguese().title()).isEqualTo("Alimentação");
        assertThat(sent.portuguese().body()).startsWith("Chegou a 80% do orçamento de ");
        assertThat(sent.toString()).doesNotContain("240", "300", "€", "EUR");
    }

    /** ADR-0020 leaves it open: one notification, the one that says more, and the other never comes. */
    @Test
    void anExpenseThatPassesBothThresholdsSendsOnlyTheHigherOne(Scenario scenario) {
        spent(31000);

        scenario.publish(recorded(food, 31000, day()))
                .andWaitForStateChange(this::alerts, alerts -> !alerts.isEmpty())
                .andVerify(alerts -> assertThat(alerts).containsExactly(80, 100));
        assertThat(sentTo(ana).topic()).endsWith("/100");

        spent(25000);
        publish(reversed(food, 6000, day()));

        assertThat(sentTo(ana).topic()).as("still only one").endsWith("/100");
    }

    @Test
    void theSecondThresholdSendsItsOwnAlertLater() {
        spent(24000);
        publish(recorded(food, 24000, day()));
        spent(30000);
        publish(recorded(food, 6000, day()));

        assertThat(alerts()).containsExactly(80, 100);
        verify(notifications).send(eq(ana), argThat(sent -> sent.topic().endsWith("/80")));
        verify(notifications).send(eq(ana), argThat(sent -> sent.topic().endsWith("/100")));
    }

    /**
     * The outbox delivers at least once. Published twice in one transaction, the listener gets it
     * twice, possibly at the same time.
     */
    @Test
    void anEventDeliveredTwiceSendsOneAlert() {
        spent(24000);
        TransactionRecorded event = recorded(food, 1000, day());

        publish(event, event);
        publish(event);

        assertThat(alerts()).containsExactly(80);
        sentTo(ana);
    }

    @Test
    void droppingBelowTheThresholdAndBackSendsNothingNew() {
        spent(24000);
        publish(recorded(food, 1000, day()));
        spent(23000);
        publish(reversed(food, 1000, day()));
        spent(24500);
        publish(recorded(food, 1500, day()));

        assertThat(alerts()).containsExactly(80);
        sentTo(ana);
    }

    @Test
    void aReversalIsReadAgainToo() {
        spent(26000);

        publish(reversed(food, 1000, day()));

        assertThat(alerts()).containsExactly(80);
        sentTo(ana);
    }

    @Test
    void whatIsNotAnExpenseOfThisMonthInABudgetedCategorySendsNothing() {
        spent(30000);
        LocalDate lastMonth = THIS_MONTH.minusMonths(1).atEndOfMonth();
        LocalDate nextMonth = THIS_MONTH.plusMonths(1).atDay(1);
        store.setFrom(ana, food, THIS_MONTH.minusMonths(1), 100L);
        when(spending.spendingByCategory(eq(ana), any())).thenReturn(Map.of(food, new Money(30000, EUR)));

        publish(
                recorded(food, 30000, lastMonth),
                reversed(food, 30000, lastMonth),
                recorded(food, 30000, nextMonth),
                recorded(UUID.randomUUID(), 30000, day()),
                new TransactionRecorded(ana, UUID.randomUUID(), TransactionType.INCOME, food, new Money(1, EUR), day()),
                new TransactionRecorded(
                        ana, UUID.randomUUID(), TransactionType.TRANSFER, null, new Money(1, EUR), day()));
        store.setFrom(ana, food, THIS_MONTH, null);
        publish(recorded(food, 1000, day()));

        assertThat(alerts()).isEmpty();
        verifyNoInteractions(notifications);
    }

    /** An imported statement of past years would otherwise store and deliver one event per row. */
    @Test
    void whatCanNeverAlertIsNotStoredInTheOutbox() {
        LocalDate longAgo = THIS_MONTH.minusMonths(2).atEndOfMonth();
        UUID entry = UUID.randomUUID();
        Money amount = new Money(1000, EUR);

        assertThat(storedFor(
                        recorded(food, 1000, longAgo),
                        reversed(food, 1000, longAgo),
                        new TransactionRecorded(ana, entry, TransactionType.INCOME, food, amount, day()),
                        new TransactionReversed(ana, entry, TransactionType.TRANSFER, null, amount, day())))
                .isZero();
        assertThat(storedFor(recorded(food, 1000, day()), reversed(food, 1000, day())))
                .isEqualTo(2);
        // Last month's may be a retry of an event that failed before the month ended.
        assertThat(storedFor(recorded(food, 1000, THIS_MONTH.minusMonths(1).atEndOfMonth())))
                .isEqualTo(1);
    }

    /** The row and the request to send are one transaction, so the hourly retry finds the alert still to send. */
    @Test
    void anAlertThatCouldNotBeAskedForLeavesNoRow() {
        spent(24000);
        doThrow(new IllegalStateException("no")).when(notifications).send(any(), any());

        transactions.executeWithoutResult(status -> events.publishEvent(recorded(food, 1000, day())));

        await().atMost(Duration.ofSeconds(10))
                .until(() -> jdbc.sql("SELECT status FROM event_publication")
                        .query(String.class)
                        .list()
                        .equals(List.of("FAILED")));
        assertThat(alerts()).isEmpty();
    }

    private void spent(long minor) {
        when(spending.spendingByCategory(ana, THIS_MONTH)).thenReturn(Map.of(food, new Money(minor, EUR)));
    }

    /** Publishes the events in one transaction and waits for the listener to finish with them all. */
    private void publish(Object... published) {
        transactions.executeWithoutResult(status -> List.of(published).forEach(events::publishEvent));
        await().atMost(Duration.ofSeconds(10))
                .until(() -> jdbc.sql("SELECT count(*) = 0 FROM event_publication")
                        .query(Boolean.class)
                        .single());
    }

    /** How many publications the events leave, in a transaction that is then rolled back. */
    private Integer storedFor(Object... published) {
        return Objects.requireNonNull(transactions.execute(status -> {
            List.of(published).forEach(events::publishEvent);
            status.setRollbackOnly();
            return jdbc.sql("SELECT count(*) FROM event_publication")
                    .query(Integer.class)
                    .single();
        }));
    }

    /** The only notification sent. */
    private Notification sentTo(UUID userId) {
        var sent = ArgumentCaptor.forClass(Notification.class);
        verify(notifications).send(eq(userId), sent.capture());
        return sent.getValue();
    }

    private List<Integer> alerts() {
        return jdbc.sql("SELECT threshold FROM budget_alerts WHERE user_id = :userId ORDER BY month, threshold")
                .param("userId", ana)
                .query((row, rowNumber) -> row.getInt("threshold"))
                .list();
    }

    private TransactionRecorded recorded(@Nullable UUID categoryId, long minor, LocalDate day) {
        return new TransactionRecorded(
                ana, UUID.randomUUID(), TransactionType.EXPENSE, categoryId, new Money(minor, EUR), day);
    }

    private TransactionReversed reversed(@Nullable UUID categoryId, long minor, LocalDate day) {
        return new TransactionReversed(
                ana, UUID.randomUUID(), TransactionType.EXPENSE, categoryId, new Money(minor, EUR), day);
    }

    private static LocalDate day() {
        return THIS_MONTH.atDay(1);
    }
}
