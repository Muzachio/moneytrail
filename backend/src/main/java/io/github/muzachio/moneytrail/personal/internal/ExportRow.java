package io.github.muzachio.moneytrail.personal.internal;

import io.github.muzachio.moneytrail.ledger.Account;
import io.github.muzachio.moneytrail.ledger.JournalEntry;
import io.github.muzachio.moneytrail.ledger.Posting;
import io.github.muzachio.moneytrail.shared.Money;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A row of the CSV export: what one transaction moved in one of the user's accounts, signed as the
 * account saw it, as its balance is (a credit card's debt is negative).
 *
 * @param categoryId the transaction's category; null for a transfer
 */
record ExportRow(
        LocalDate occurredOn,
        UserTransaction.Type type,
        String description,
        @Nullable UUID categoryId,
        Account account,
        Money amount) {

    /**
     * One row for each posting of the entry to one of the user's accounts, money out first. Every
     * shape of transaction follows from that: an expense or an income has one, a transfer two, and the
     * share of a group's expense the user paid for others too (ADR-0015) one for the account it was
     * paid from and one for the group's account, which add up to the share. A transaction's postings
     * to the user's accounts add up to minus what it posts to its category, so the rows of all the
     * accounts add up to income less spending.
     *
     * @param accounts the accounts of the entry's ledger, by id
     * @param onlyAccountId the one account to write the rows of, or null for all of them
     */
    static List<ExportRow> of(JournalEntry entry, Map<UUID, Account> accounts, @Nullable UUID onlyAccountId) {
        UserTransaction transaction = UserTransaction.of(entry, accounts, false)
                .orElseThrow(() -> new IllegalStateException(
                        "Journal entry " + entry.id() + " does not read back as a transaction"));
        return entry.postings().stream()
                .filter(posting -> onlyAccountId == null || onlyAccountId.equals(posting.accountId()))
                .sorted(Comparator.comparingLong(posting -> posting.amount().minor()))
                .<ExportRow>mapMulti((posting, rows) -> {
                    Account account = accounts.get(posting.accountId());
                    if (account != null && UserAccount.Type.of(account).isPresent()) {
                        rows.accept(rowOf(transaction, account, posting));
                    }
                })
                .toList();
    }

    private static ExportRow rowOf(UserTransaction transaction, Account account, Posting posting) {
        return new ExportRow(
                transaction.occurredOn(),
                transaction.type(),
                transaction.description(),
                transaction.categoryId(),
                account,
                posting.amount());
    }
}
