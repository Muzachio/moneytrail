package io.github.muzachio.moneytrail.personal;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

    /**
     * Records several transactions from one source, as {@link #record} does each, all of them or none:
     * they are all checked before the first is recorded. It locks the balances of every account they
     * touch at the start, so the person's other transactions wait for this one instead of
     * deadlocking with it.
     *
     * @return the ids of the new transactions, in the same order
     * @throws TransactionsRefusedException when one of them is refused, with its place in the list
     */
    List<UUID> recordAll(UUID userId, List<NewTransaction> transactions, TransactionOrigin origin);

    /**
     * Runs the checks of {@link #record} and records nothing, for a module that keeps a transaction
     * to record later, such as a recurring rule: the person learns that it would be refused when they
     * save it, not on the day it falls due. It refuses with the same exceptions, in the caller's
     * transaction too.
     *
     * @param mayBeArchived accounts and categories that may be archived: a paused rule records
     *     nothing, so it may keep one it already had
     */
    void check(UUID userId, NewTransaction transaction, Set<UUID> mayBeArchived);

    /**
     * Refuses an account that no new transaction of the person's could use, with the exceptions of
     * {@link #record} ({@code account_not_found}, {@code account_from_group}, {@code
     * account_archived}): for a module that takes an account before it has any transaction, such as an
     * import's file. In the caller's transaction too.
     */
    void checkAccount(UUID userId, UUID accountId);

    /**
     * The transactions of the person's recorded from these sources that are still in effect, edited
     * or not: for each, its version in effect, the one no reversal has taken back. A transaction that
     * was reversed is left out, and so is a source that recorded none in the person's ledger. A
     * receipt is recorded already only while its transaction is in effect (ADR-0019).
     *
     * <p>In the caller's transaction too, so a caller that holds a lock reads what was committed
     * before it got the lock.
     *
     * @return the source each version in effect was recorded from, by the version's id
     */
    Map<UUID, UUID> inEffect(UUID userId, TransactionOrigin.Kind kind, Collection<UUID> sourceIds);
}
