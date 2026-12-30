package io.github.muzachio.moneytrail.budgets.internal;

import io.github.muzachio.moneytrail.shared.DomainException;
import java.util.UUID;
import org.springframework.http.HttpStatus;

/** The codes are listed in api/openapi.yaml (CategoryNotFound, BudgetRefused). */
final class BudgetException extends DomainException {

    private BudgetException(HttpStatus status, String code, String message) {
        super(status, code, message);
    }

    /** Also for another user's category, so that whether it exists is not revealed. */
    static BudgetException categoryNotFound(UUID categoryId) {
        return new BudgetException(
                HttpStatus.NOT_FOUND, "category_not_found", "There is no category " + categoryId + ".");
    }

    static BudgetException categoryArchived(UUID categoryId) {
        return refused("category_archived", "Category " + categoryId + " is archived.");
    }

    static BudgetException notAnExpenseCategory(UUID categoryId) {
        return refused("category_kind_mismatch", "Category " + categoryId + " is not an expense category.");
    }

    // The code passed the schema's pattern, three capital letters, so it is safe in a message.
    static BudgetException currencyMismatch(String currencyCode) {
        return refused(
                "currency_mismatch", "The limit is in " + currencyCode + ", not in the currency of the category.");
    }

    private static BudgetException refused(String code, String message) {
        return new BudgetException(HttpStatus.UNPROCESSABLE_CONTENT, code, message);
    }
}
