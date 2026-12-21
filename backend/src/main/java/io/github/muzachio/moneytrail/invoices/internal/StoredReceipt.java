package io.github.muzachio.moneytrail.invoices.internal;

import java.time.Instant;
import java.util.UUID;

/**
 * A receipt the user recorded, as its QR code gave it, whatever the transaction says now.
 *
 * @param transactionId the transaction recorded from it, as first recorded: an edit's correction
 *     keeps the receipt as its origin, so the transaction's trail leads to the version in effect
 */
record StoredReceipt(UUID id, UUID transactionId, Receipt receipt, Instant recordedAt) {}
