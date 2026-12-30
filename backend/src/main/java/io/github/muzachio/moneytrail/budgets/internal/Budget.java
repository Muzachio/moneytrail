package io.github.muzachio.moneytrail.budgets.internal;

import io.github.muzachio.moneytrail.personal.CategoryLabel;
import io.github.muzachio.moneytrail.shared.Money;
import java.util.UUID;

/** An expense category's budget in one month: the limit it had then and what the month took of it. */
record Budget(UUID categoryId, CategoryLabel label, Money limit, Money spent) {

    /** Negative once the month went over the limit. */
    Money left() {
        return limit.minus(spent);
    }
}
