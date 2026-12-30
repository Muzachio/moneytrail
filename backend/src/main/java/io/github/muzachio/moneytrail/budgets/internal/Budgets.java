package io.github.muzachio.moneytrail.budgets.internal;

import io.github.muzachio.moneytrail.personal.CategoryLabel;
import io.github.muzachio.moneytrail.personal.PersonalLedgerQueries;
import io.github.muzachio.moneytrail.personal.TransactionType;
import io.github.muzachio.moneytrail.reports.SpendingQueries;
import io.github.muzachio.moneytrail.shared.Money;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A person's budgets (ADR-0020): a monthly limit for an expense category from a month on, and how it
 * goes. Setting and removing one take the month they apply from, which the API always makes the
 * current one, so the months before it keep the limit they had.
 */
@Service
@Transactional
class Budgets {

    private static final ZoneId TIME_ZONE = ZoneId.of("Europe/Lisbon");

    private final BudgetStore store;
    private final PersonalLedgerQueries personalLedgers;
    private final SpendingQueries spending;

    Budgets(BudgetStore store, PersonalLedgerQueries personalLedgers, SpendingQueries spending) {
        this.store = store;
        this.personalLedgers = personalLedgers;
        this.spending = spending;
    }

    static YearMonth currentMonth() {
        return YearMonth.now(TIME_ZONE);
    }

    /** The budgets in effect in a month, an archived category's included, oldest category first. */
    @Transactional(readOnly = true)
    List<Budget> in(YearMonth month, UUID userId) {
        Map<UUID, Long> limits = store.limitsIn(userId, month);
        if (limits.isEmpty()) {
            return List.of();
        }
        Map<UUID, CategoryLabel> labels = categoriesOf(userId);
        Map<UUID, Money> spent = spending.spendingByCategory(userId, month);
        return limits.entrySet().stream()
                .map(limit -> budget(limit.getKey(), labels, money(limit.getValue()), spent))
                .toList();
    }

    /** Returns the budget as it is in that month. */
    Budget setFrom(YearMonth month, UUID userId, UUID categoryId, Money limit) {
        UUID ledgerId =
                personalLedgers.ledgerOf(userId).orElseThrow(() -> BudgetException.categoryNotFound(categoryId));
        Map<UUID, CategoryLabel> labels = personalLedgers.categoryLabels(ledgerId);
        if (!labels.containsKey(categoryId)) {
            throw BudgetException.categoryNotFound(categoryId);
        }
        TransactionType type = personalLedgers.activeCategories(ledgerId).get(categoryId);
        if (type == null) {
            throw BudgetException.categoryArchived(categoryId);
        }
        if (type != TransactionType.EXPENSE) {
            throw BudgetException.notAnExpenseCategory(categoryId);
        }
        if (!limit.currency().equals(personalLedgers.currency())) {
            throw BudgetException.currencyMismatch(limit.currency().getCurrencyCode());
        }
        store.setFrom(userId, categoryId, month, limit.minor());
        return budget(categoryId, labels, limit, spending.spendingByCategory(userId, month));
    }

    /** A category without a limit in that month stays without one, and nothing is written. */
    void removeFrom(YearMonth month, UUID userId, UUID categoryId) {
        if (!categoriesOf(userId).containsKey(categoryId)) {
            throw BudgetException.categoryNotFound(categoryId);
        }
        if (store.limitsIn(userId, month).containsKey(categoryId)) {
            store.setFrom(userId, categoryId, month, null);
        }
    }

    /** Archived ones included. None for a user without a ledger yet (a session from before #42). */
    private Map<UUID, CategoryLabel> categoriesOf(UUID userId) {
        return personalLedgers
                .ledgerOf(userId)
                .map(personalLedgers::categoryLabels)
                .orElseGet(Map::of);
    }

    private Budget budget(UUID categoryId, Map<UUID, CategoryLabel> labels, Money limit, Map<UUID, Money> spent) {
        CategoryLabel label = labels.get(categoryId);
        if (label == null) {
            throw new IllegalStateException("Category " + categoryId + " has a budget but no label");
        }
        return new Budget(categoryId, label, limit, spent.getOrDefault(categoryId, money(0)));
    }

    /** A limit is kept in its category's currency, which is the ledger's. */
    private Money money(long minor) {
        return new Money(minor, personalLedgers.currency());
    }
}
