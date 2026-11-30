package io.github.muzachio.moneytrail.groups.internal;

import io.github.muzachio.moneytrail.groups.KnownExpenseCategory;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The category a request picks for an expense: one the app knows, or the id of one of the group's
 * own, which {@link GroupCategories#forExpense} checks against the group.
 */
record CategoryChoice(
        @Nullable KnownExpenseCategory known, @Nullable UUID groupCategoryId) {

    CategoryChoice {
        // The schema cannot say "one of the two"; the same code as its rules' failures (BadRequest).
        if ((known == null) == (groupCategoryId == null)) {
            throw GroupExpenseException.badRequest("Send category or groupCategoryId, one of them.");
        }
    }

    static CategoryChoice known(KnownExpenseCategory category) {
        return new CategoryChoice(category, null);
    }

    static CategoryChoice own(UUID groupCategoryId) {
        return new CategoryChoice(null, groupCategoryId);
    }
}
