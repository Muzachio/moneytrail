package io.github.muzachio.moneytrail.invoices.internal;

import io.github.muzachio.moneytrail.shared.DomainException;
import java.util.UUID;
import org.springframework.http.HttpStatus;

/** The codes are listed in api/openapi.yaml (ReceiptNotFound, ReceiptConflict, ReceiptRefused). */
final class ReceiptException extends DomainException {

    private ReceiptException(HttpStatus status, String code, String message) {
        super(status, code, message);
    }

    /** Also for another user's receipt, so that whether it exists is not revealed. */
    static ReceiptException notFound(UUID receiptId) {
        return new ReceiptException(
                HttpStatus.NOT_FOUND, "receipt_not_found", "There is no receipt " + receiptId + ".");
    }

    /** The transaction is the user's own, the version in effect, which the draft names too. */
    static ReceiptException alreadyRecorded(UUID transactionId) {
        return new ReceiptException(
                HttpStatus.CONFLICT,
                "receipt_already_recorded",
                "This receipt is already recorded, in transaction " + transactionId
                        + ". Reverse that transaction to record it again.");
    }

    // The same code as personal's (TransactionRefused): the code passed the schema's pattern, three
    // capital letters, so it is safe in a message.
    static ReceiptException currencyMismatch(String currencyCode) {
        return new ReceiptException(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "currency_mismatch",
                "The amount is in " + currencyCode + ", not in the currency of its accounts.");
    }
}
