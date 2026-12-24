package io.github.muzachio.moneytrail.recurring.internal;

import io.github.muzachio.moneytrail.shared.Money;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What {@code PATCH /v1/recurring-rules/{id}} sends: a null property is one left as it is. Removing
 * the end is {@code noEnd} rather than a null {@code endsOn}, which the generated model cannot tell
 * from a missing one.
 */
record RuleChange(
        @Nullable Money amount,
        @Nullable String description,
        @Nullable UUID categoryId,
        @Nullable UUID accountId,
        @Nullable UUID fromAccountId,
        @Nullable UUID toAccountId,
        @Nullable LocalDate endsOn,
        boolean noEnd,
        @Nullable Boolean paused) {

    RuleChange {
        if (endsOn != null && noEnd) {
            throw RecurringRuleException.badRequest("Send endsOn or noEnd, not both.");
        }
    }

    /** Nothing to change: {@code noEnd: false} changes nothing either. */
    boolean isEmpty() {
        return amount == null
                && description == null
                && categoryId == null
                && accountId == null
                && fromAccountId == null
                && toAccountId == null
                && endsOn == null
                && !noEnd
                && paused == null;
    }
}
