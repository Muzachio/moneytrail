package io.github.muzachio.moneytrail.personal;

import io.github.muzachio.moneytrail.shared.Money;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A version of a person's transaction no longer counts: it was reversed, on its own or by an edit,
 * which then publishes {@link TransactionRecorded} for the correction. Published in the transaction
 * that posts the reversal.
 *
 * <p>It says what was taken back, the type, category, amount and date of that version, so a listener
 * knows which category and month changed even when the correction moved the transaction to another
 * one. Like {@link TransactionRecorded}, it carries no description.
 *
 * @param transactionId the id of the version taken back
 * @param categoryId that version's category, none for a transfer
 */
public record TransactionReversed(
        UUID userId,
        UUID transactionId,
        TransactionType type,
        @Nullable UUID categoryId,
        Money amount,
        LocalDate occurredOn) {}
