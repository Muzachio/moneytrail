package io.github.muzachio.moneytrail.budgets.internal;

import io.github.muzachio.moneytrail.notifications.Notification;
import io.github.muzachio.moneytrail.notifications.Notifications;
import io.github.muzachio.moneytrail.personal.PersonalLedgerQueries;
import io.github.muzachio.moneytrail.personal.TranslatedName;
import io.github.muzachio.moneytrail.reports.SpendingQueries;
import io.github.muzachio.moneytrail.shared.Money;
import java.time.YearMonth;
import java.time.format.TextStyle;
import java.util.Locale;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Asks for an alert when a category's spending reaches 80% or 100% of its budget, at most once per
 * budget, month and threshold (ADR-0020).
 *
 * <p>It reads the month's spending again instead of adding up what it is told, so whatever the order
 * the changes are heard in, or how often, each one leads to the same answer. The row of each
 * threshold and the notification are written in one transaction, so neither exists without the other.
 */
@Service
@Transactional
class BudgetAlerts {

    private static final Locale PORTUGUESE = Locale.forLanguageTag("pt-PT");

    private final BudgetStore store;
    private final SpendingQueries spending;
    private final PersonalLedgerQueries personalLedgers;
    private final Notifications notifications;

    BudgetAlerts(
            BudgetStore store,
            SpendingQueries spending,
            PersonalLedgerQueries personalLedgers,
            Notifications notifications) {
        this.store = store;
        this.spending = spending;
        this.personalLedgers = personalLedgers;
        this.notifications = notifications;
    }

    /**
     * Something changed what a category took in a month, up or down.
     *
     * <p>When both thresholds are new at once, because one expense passed the two, only the 100% is
     * sent: the 80% would say less about the same expense at the same moment. Its row is written all
     * the same, so it is not sent later either.
     */
    void spendingChanged(UUID userId, UUID categoryId, YearMonth month) {
        Long limitMinor = store.limitsIn(userId, month).get(categoryId);
        if (limitMinor == null) {
            return;
        }
        Money limit = new Money(limitMinor, personalLedgers.currency());
        Money spent = spending.spendingByCategory(userId, month).getOrDefault(categoryId, Money.zero(limit.currency()));
        Threshold highest = highestNew(userId, categoryId, month, spent, limit);
        if (highest != null) {
            notifications.send(userId, notification(categoryId, nameOf(userId, categoryId), month, highest));
        }
    }

    private @Nullable Threshold highestNew(UUID userId, UUID categoryId, YearMonth month, Money spent, Money limit) {
        Threshold highest = null;
        for (Threshold threshold : Threshold.values()) {
            if (threshold.isReached(spent, limit) && store.addAlert(userId, categoryId, month, threshold)) {
                highest = threshold;
            }
        }
        return highest;
    }

    private TranslatedName nameOf(UUID userId, UUID categoryId) {
        return personalLedgers
                .ledgerOf(userId)
                .flatMap(ledgerId -> personalLedgers.categoryName(ledgerId, categoryId))
                .orElseThrow(() -> new IllegalStateException("Category " + categoryId + " has a budget but no name"));
    }

    /** Never an amount: anyone can read it on a locked screen (ADR-0022). */
    private static Notification notification(
            UUID categoryId, TranslatedName name, YearMonth month, Threshold threshold) {
        int percent = threshold.percent();
        return new Notification(
                "budget/" + categoryId + "/" + month + "/" + percent,
                "/budgets",
                new Notification.Text(
                        name.english(),
                        "Reached " + percent + "% of its budget for " + nameOf(month, Locale.ENGLISH) + "."),
                new Notification.Text(
                        name.portuguese(),
                        "Chegou a " + percent + "% do orçamento de " + nameOf(month, PORTUGUESE) + "."));
    }

    private static String nameOf(YearMonth month, Locale language) {
        return month.getMonth().getDisplayName(TextStyle.FULL_STANDALONE, language);
    }
}
