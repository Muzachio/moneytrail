package io.github.muzachio.moneytrail.invoices.internal;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What the transaction dialog starts from when a receipt is scanned (ADR-0019).
 *
 * @param description the name the user gave the merchant, or its tax ID when they never saved one
 *     of its receipts
 * @param categoryId the category the dialog suggests, one the user may still use for this receipt's
 *     type of transaction
 * @param recorded the receipt's recording whose transaction is still in effect, if it has one
 */
record Draft(
        Receipt receipt,
        String description,
        @Nullable UUID categoryId,
        @Nullable Recorded recorded) {

    /**
     * @param transactionId the version in effect of the transaction recorded from the receipt
     */
    record Recorded(UUID receiptId, UUID transactionId) {}
}
