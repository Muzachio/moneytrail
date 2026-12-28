package io.github.muzachio.moneytrail.imports.internal;

import io.github.muzachio.moneytrail.personal.AccountMovement;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** A row of a statement next to what the person already has. */
sealed interface ReviewedRow {

    /** @param problem why it cannot be recorded */
    record Unreadable(int line, StatementRow.Problem problem) implements ReviewedRow {}

    /**
     * @param hash the row's, by which a later import of it is spotted
     * @param categoryId the suggested category, of the row's type and active, if there is one
     */
    record Readable(
            StatementRow.Read row, String hash, @Nullable UUID categoryId, Duplicate duplicate)
            implements ReviewedRow {}

    /** Whether the account seems to have the row already. */
    sealed interface Duplicate {

        record None() implements Duplicate {}

        /** An earlier import recorded this very row. */
        record ImportedBefore() implements Duplicate {}

        /** A transaction of the same amount, a few days away at most. */
        record LooksRecorded(AccountMovement as) implements Duplicate {}
    }
}
