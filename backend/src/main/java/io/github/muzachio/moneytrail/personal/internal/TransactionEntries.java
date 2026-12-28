package io.github.muzachio.moneytrail.personal.internal;

import io.github.muzachio.moneytrail.ledger.Account;
import io.github.muzachio.moneytrail.ledger.JournalEntry;
import io.github.muzachio.moneytrail.ledger.LedgerService;
import io.github.muzachio.moneytrail.ledger.NewJournalEntry;
import io.github.muzachio.moneytrail.personal.TransactionOrigin;
import io.github.muzachio.moneytrail.personal.TransactionRecorded;
import io.github.muzachio.moneytrail.personal.TransactionReversed;
import io.github.muzachio.moneytrail.personal.TransactionType;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Every write of a personal transaction to the ledger goes through here, so none forgets its events
 * (ADR-0018): a new version publishes {@link TransactionRecorded}, a version taken back {@link
 * TransactionReversed}, both in the transaction that posts the entry, and a correction keeps the
 * origin of the version it replaces. Opening balances, of an account or of a group's mirror, are not
 * transactions and are posted to the ledger directly.
 *
 * <p>The events are read back from the entries as the API shows them ({@link UserTransaction#of}), so
 * the share of a group's expense is spending of the share in the person's category, as the reports
 * count it.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class TransactionEntries {

    private final LedgerService ledger;
    private final TransactionOrigins origins;
    private final ApplicationEventPublisher events;

    TransactionEntries(LedgerService ledger, TransactionOrigins origins, ApplicationEventPublisher events) {
        this.ledger = ledger;
        this.origins = origins;
        this.events = events;
    }

    /**
     * Records a new transaction, or a group entry of the mirror.
     *
     * @param userId the person whose ledger it is in
     * @param accounts the accounts of that ledger, by id
     */
    JournalEntry post(UUID userId, NewJournalEntry entry, Map<UUID, Account> accounts) {
        JournalEntry posted = ledger.post(entry);
        events.publishEvent(recorded(userId, posted, accounts));
        return posted;
    }

    /** Records a transaction that another module recorded from {@code origin} (ADR-0018). */
    JournalEntry post(UUID userId, NewJournalEntry entry, Map<UUID, Account> accounts, TransactionOrigin origin) {
        JournalEntry posted = post(userId, entry, accounts);
        origins.save(posted.id(), origin);
        return posted;
    }

    /** Records, together, transactions that another module recorded from {@code origin} (ADR-0021). */
    List<JournalEntry> postAll(
            UUID userId, List<NewJournalEntry> entries, Map<UUID, Account> accounts, TransactionOrigin origin) {
        List<JournalEntry> posted = ledger.postAll(entries);
        origins.saveAll(posted.stream().map(JournalEntry::id).toList(), origin);
        posted.forEach(entry -> events.publishEvent(recorded(userId, entry, accounts)));
        return posted;
    }

    /** Reverses {@code entryId} and records {@code correction} in its place, with its origin. */
    JournalEntry replace(UUID userId, UUID entryId, NewJournalEntry correction, Map<UUID, Account> accounts) {
        JournalEntry replaced = entry(entryId);
        JournalEntry corrected = ledger.replace(entryId, correction);
        origins.carry(entryId, corrected.id());
        events.publishEvent(reversed(userId, replaced, accounts));
        events.publishEvent(recorded(userId, corrected, accounts));
        return corrected;
    }

    /** Reverses {@code entryId} without a correction, as the person whose ledger it is in. */
    JournalEntry reverse(UUID userId, UUID entryId, Map<UUID, Account> accounts) {
        JournalEntry reversed = entry(entryId);
        JournalEntry reversal = ledger.reverse(entryId, userId);
        events.publishEvent(reversed(userId, reversed, accounts));
        return reversal;
    }

    private JournalEntry entry(UUID entryId) {
        return ledger.findEntry(entryId)
                .orElseThrow(() -> new IllegalStateException("No journal entry " + entryId + " to take back"));
    }

    private static TransactionRecorded recorded(UUID userId, JournalEntry entry, Map<UUID, Account> accounts) {
        UserTransaction transaction = transactionOf(entry, accounts);
        return new TransactionRecorded(
                userId,
                transaction.id(),
                typeOf(transaction),
                transaction.categoryId(),
                transaction.amount(),
                transaction.occurredOn());
    }

    private static TransactionReversed reversed(UUID userId, JournalEntry entry, Map<UUID, Account> accounts) {
        UserTransaction transaction = transactionOf(entry, accounts);
        return new TransactionReversed(
                userId,
                transaction.id(),
                typeOf(transaction),
                transaction.categoryId(),
                transaction.amount(),
                transaction.occurredOn());
    }

    /** Every entry posted here is a transaction; one that is not would fail the list endpoint as well. */
    private static UserTransaction transactionOf(JournalEntry entry, Map<UUID, Account> accounts) {
        return UserTransaction.of(entry, accounts, false)
                .orElseThrow(() -> new IllegalStateException(
                        "Journal entry " + entry.id() + " does not read back as a transaction"));
    }

    private static TransactionType typeOf(UserTransaction transaction) {
        return switch (transaction.type()) {
            case EXPENSE -> TransactionType.EXPENSE;
            case INCOME -> TransactionType.INCOME;
            case TRANSFER -> TransactionType.TRANSFER;
        };
    }
}
