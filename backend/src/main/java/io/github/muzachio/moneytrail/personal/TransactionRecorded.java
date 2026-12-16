package io.github.muzachio.moneytrail.personal;

import io.github.muzachio.moneytrail.shared.Money;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A version of a person's transaction now counts: a new transaction, whoever recorded it, the
 * correction of an edit, or an entry the mirror of a group recorded (ADR-0015, ADR-0018). Published in
 * the transaction that posts it, so a listener through the outbox hears of it if and only if it
 * exists.
 *
 * <p>It carries no description: the outbox keeps a copy of every event, and a listener that needs
 * more reads the transaction from the ledger.
 *
 * @param userId the person whose ledger it is in
 * @param transactionId the id of this version, its journal entry's
 * @param categoryId the expense or income category, none for a transfer
 * @param amount above zero; {@code type} says in which direction it moved
 */
public record TransactionRecorded(
        UUID userId,
        UUID transactionId,
        TransactionType type,
        @Nullable UUID categoryId,
        Money amount,
        LocalDate occurredOn) {}
