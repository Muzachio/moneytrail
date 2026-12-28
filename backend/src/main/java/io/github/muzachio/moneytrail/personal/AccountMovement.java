package io.github.muzachio.moneytrail.personal;

import io.github.muzachio.moneytrail.shared.Money;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What a transaction moved in one of the person's accounts, as a bank statement lists it.
 *
 * @param transactionId the version in effect, its journal entry's id
 * @param amount signed as the account saw it: below zero for money out
 * @param origin what recorded it, or null when the person did
 */
public record AccountMovement(
        UUID transactionId,
        LocalDate occurredOn,
        String description,
        Money amount,
        TransactionOrigin.@Nullable Kind origin) {}
