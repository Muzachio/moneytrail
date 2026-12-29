package io.github.muzachio.moneytrail.imports.internal;

import io.github.muzachio.moneytrail.personal.NewTransaction;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What the person wants a row recorded as: an expense or an income, by the row's own direction, in a
 * category, or a transfer to or from another of their accounts. A row without one is left out.
 */
record RowChoice(
        int line, @Nullable UUID categoryId, @Nullable UUID transferAccountId) {

    RowChoice {
        if ((categoryId == null) == (transferAccountId == null)) {
            throw ImportException.badRequest("A row goes in a category or is a transfer: one of the two.");
        }
    }

    /** @param accountId the account the statement is of */
    NewTransaction on(StatementRow.Read row, UUID accountId) {
        boolean out = row.amountMinor() < 0;
        if (transferAccountId != null) {
            return new NewTransaction.Transfer(
                    out ? accountId : transferAccountId,
                    out ? transferAccountId : accountId,
                    row.amount(),
                    row.occurredOn(),
                    row.description());
        }
        if (categoryId == null) {
            throw new IllegalStateException("Neither a category nor an account, which the constructor refuses");
        }
        return out
                ? new NewTransaction.Expense(categoryId, accountId, row.amount(), row.occurredOn(), row.description())
                : new NewTransaction.Income(categoryId, accountId, row.amount(), row.occurredOn(), row.description());
    }
}
