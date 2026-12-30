package io.github.muzachio.moneytrail.budgets.internal;

import io.github.muzachio.moneytrail.personal.TransactionRecorded;
import io.github.muzachio.moneytrail.personal.TransactionReversed;
import io.github.muzachio.moneytrail.personal.TransactionType;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Tells {@link BudgetAlerts} which category's spending changed (ADR-0020). Through the outbox
 * (ADR-0014): after the transaction is recorded, in a thread and a database transaction of its own, so
 * recording an expense never waits for its budget nor fails on it, and a failure is resubmitted within
 * the hour. The methods are public for Spring's proxies.
 *
 * <p>Only the month in progress alerts, in Lisbon's calendar: nothing can be done about a month that
 * is over, and a statement of a past year would otherwise send dozens. An event delivered after its
 * month ended sends nothing either.
 */
@Component
class BudgetAlertListener {

    private static final String WORTH_STORING =
            "@budgetAlertListener.isWorthStoring(#root.args[0].type(), #root.args[0].occurredOn())";

    private final BudgetAlerts alerts;

    BudgetAlertListener(BudgetAlerts alerts) {
        this.alerts = alerts;
    }

    @ApplicationModuleListener(condition = WORTH_STORING)
    public void on(TransactionRecorded event) {
        spendingChanged(event.userId(), event.type(), event.categoryId(), event.occurredOn());
    }

    /** Less was spent, but more than 80% may still be, if the limit was set after the expenses. */
    @ApplicationModuleListener(condition = WORTH_STORING)
    public void on(TransactionReversed event) {
        spendingChanged(event.userId(), event.type(), event.categoryId(), event.occurredOn());
    }

    /**
     * Asked before the event is stored in the outbox, so a statement of thousands of old rows leaves
     * no publication for each. Last month's are let through, although they alert no one: the condition
     * is asked again when a failed event is resubmitted, and one that turned false in between, because
     * the month ended, would keep the listener from ever completing it.
     */
    public boolean isWorthStoring(TransactionType type, LocalDate day) {
        return type == TransactionType.EXPENSE
                && !YearMonth.from(day).isBefore(Budgets.currentMonth().minusMonths(1));
    }

    private void spendingChanged(UUID userId, TransactionType type, @Nullable UUID categoryId, LocalDate day) {
        YearMonth month = YearMonth.from(day);
        if (type == TransactionType.EXPENSE && categoryId != null && month.equals(Budgets.currentMonth())) {
            alerts.spendingChanged(userId, categoryId, month);
        }
    }
}
