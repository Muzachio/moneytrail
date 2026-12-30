package io.github.muzachio.moneytrail.budgets.internal;

import io.github.muzachio.moneytrail.shared.Money;

/** How much of a budget must be spent for an alert, from the lowest up. */
enum Threshold {
    NEARLY_SPENT(80),
    SPENT(100);

    private final int percent;

    Threshold(int percent) {
        this.percent = percent;
    }

    int percent() {
        return percent;
    }

    /**
     * {@code spent × 100 ≥ limit × percent} (ADR-0020), in whole numbers. The division, rounded up,
     * moves the 100 to the limit's side, which the API keeps to 2^53 − 1: what was spent has no such
     * bound, and 100 times it might not fit a {@code long}.
     */
    boolean isReached(Money spent, Money limit) {
        return spent.minor() >= Math.ceilDiv(Math.multiplyExact(limit.minor(), percent), 100);
    }
}
