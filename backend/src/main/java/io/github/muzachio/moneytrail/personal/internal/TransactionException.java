package io.github.muzachio.moneytrail.personal.internal;

import io.github.muzachio.moneytrail.shared.DomainException;
import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;

/**
 * The codes are listed in api/openapi.yaml (TransactionNotFound, ReversalConflict, TransactionRefused,
 * BadExportQuery).
 */
final class TransactionException extends DomainException {

    private TransactionException(HttpStatus status, String code, String message) {
        super(status, code, message);
    }

    /**
     * Also for another user's transaction, so that whether it exists is not revealed, and for the
     * entries that are not transactions: reversals and opening balances.
     */
    static TransactionException notFound(UUID transactionId) {
        return new TransactionException(
                HttpStatus.NOT_FOUND, "transaction_not_found", "There is no transaction " + transactionId + ".");
    }

    static TransactionException alreadyReversed(UUID transactionId) {
        return new TransactionException(
                HttpStatus.CONFLICT,
                "transaction_already_reversed",
                "Transaction " + transactionId + " was already reversed.");
    }

    /** Also for another user's account, a category and the opening balances account. */
    static TransactionException accountNotFound(UUID accountId) {
        return refused("account_not_found", "There is no account " + accountId + ".");
    }

    /** Also for another user's category and an account. */
    static TransactionException categoryNotFound(UUID categoryId) {
        return refused("category_not_found", "There is no category " + categoryId + ".");
    }

    static TransactionException categoryKindMismatch(UUID categoryId, UserTransaction.Type type) {
        return refused(
                "category_kind_mismatch",
                "Category " + categoryId + " is not an " + type.name().toLowerCase(Locale.ROOT) + " category.");
    }

    static TransactionException accountArchived(UUID accountId) {
        return refused("account_archived", "Account " + accountId + " is archived.");
    }

    static TransactionException categoryArchived(UUID categoryId) {
        return refused("category_archived", "Category " + categoryId + " is archived.");
    }

    /** A group's account only holds what the mirror records (ADR-0015). */
    static TransactionException accountFromGroup(UUID accountId) {
        return refused(
                "account_from_group",
                "Account " + accountId + " is a group's: it only records your share of the group.");
    }

    static TransactionException transactionFromGroup(UUID transactionId) {
        return refused(
                "transaction_from_group",
                "Transaction " + transactionId + " records your share of a group: change it in the group.");
    }

    static TransactionException accountChangeRefused(UUID transactionId) {
        return refused(
                "account_change_refused",
                "Transaction " + transactionId + " moved no money of yours, so it has no account to change.");
    }

    // The code passed the schema's pattern (three capital letters), so it is safe in a message.
    static TransactionException currencyMismatch(String currencyCode) {
        return refused(
                "currency_mismatch", "The amount is in " + currencyCode + ", not in the currency of its accounts.");
    }

    /** The export's period (api/openapi.yaml, BadExportQuery), with the reports' code for the same rule. */
    static TransactionException invalidPeriod(LocalDate from, LocalDate to) {
        return new TransactionException(
                HttpStatus.BAD_REQUEST,
                "invalid_period",
                "The period ends on " + to + ", before it starts on " + from + ".");
    }

    // The same code as the schema rules' failures (api/openapi.yaml, BadRequest).
    static TransactionException badRequest(String message) {
        return new TransactionException(HttpStatus.BAD_REQUEST, "bad_request", message);
    }

    private static TransactionException refused(String code, String message) {
        return new TransactionException(HttpStatus.UNPROCESSABLE_CONTENT, code, message);
    }
}
