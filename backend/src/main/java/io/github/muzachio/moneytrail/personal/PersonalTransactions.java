package io.github.muzachio.moneytrail.personal;

import java.util.UUID;

/**
 * How another module ({@code invoices}, {@code recurring}, {@code imports}) records a personal
 * transaction (ADR-0018). It never posts to the ledger itself: this runs the checks of {@code POST
 * /v1/transactions} and publishes the same {@link TransactionRecorded}, so the transaction is an
 * ordinary one, which the person edits and reverses as any other.
 */
public interface PersonalTransactions {

    /**
     * Records the transaction in the person's ledger, with its origin, in the caller's database
     * transaction, so the caller writes its own row (the receipt, the rule's occurrence, the import's
     * row) with the id returned and neither exists without the other. It refuses to run outside a
     * transaction.
     *
     * <p>A refusal is a {@link io.github.muzachio.moneytrail.shared.DomainException} with the stable
     * code the personal endpoint answers ({@code account_not_found}, {@code category_archived},
     * {@code account_from_group}, ...). It marks the transaction for rollback, so a caller that must
     * keep something after a refusal records in a transaction of its own.
     *
     * @return the id of the new transaction, its journal entry's
     */
    UUID record(UUID userId, NewTransaction transaction, TransactionOrigin origin);
}
