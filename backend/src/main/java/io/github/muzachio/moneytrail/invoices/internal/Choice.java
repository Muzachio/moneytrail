package io.github.muzachio.moneytrail.invoices.internal;

import io.github.muzachio.moneytrail.shared.Money;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What the user chose when saving a receipt. The amount and the day are the transaction's when they
 * differ from the receipt's (a receipt paid partly in cash); the receipt keeps what its code said.
 */
record Choice(
        UUID accountId,
        UUID categoryId,
        String description,
        @Nullable Money amount,
        @Nullable LocalDate occurredOn) {}
