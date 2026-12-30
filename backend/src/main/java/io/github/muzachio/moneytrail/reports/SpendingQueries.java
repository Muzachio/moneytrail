package io.github.muzachio.moneytrail.reports;

import io.github.muzachio.moneytrail.shared.Money;
import java.time.YearMonth;
import java.util.Map;
import java.util.UUID;

/**
 * What the modules that compare a person's spending with something, such as {@code budgets}, may ask
 * of the reports, so that none of them reads the ledger's tables or adds spending up on its own
 * (ADR-0020).
 */
public interface SpendingQueries {

    /**
     * What each expense category of the person's ledger took in a calendar month: the amounts the
     * spending report shows for it, where a reversal cancels its entry and the person's share of a
     * group's expense counts. A category with nothing spent is left out.
     */
    Map<UUID, Money> spendingByCategory(UUID userId, YearMonth month);
}
