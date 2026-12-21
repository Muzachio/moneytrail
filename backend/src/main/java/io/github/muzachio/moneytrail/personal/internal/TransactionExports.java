package io.github.muzachio.moneytrail.personal.internal;

import static java.util.stream.Collectors.toMap;

import io.github.muzachio.moneytrail.ledger.Account;
import io.github.muzachio.moneytrail.ledger.AccountKind;
import io.github.muzachio.moneytrail.ledger.EntryFilter;
import io.github.muzachio.moneytrail.ledger.EntryPage;
import io.github.muzachio.moneytrail.ledger.EntryPosition;
import io.github.muzachio.moneytrail.ledger.JournalEntry;
import io.github.muzachio.moneytrail.ledger.LedgerService;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The CSV export of the user's transactions (api/openapi.yaml, {@code exportTransactions}): the
 * entries in effect that {@link Transactions#list} shows, a page at a time, one row for each account
 * they move ({@link ExportRow}).
 */
@Service
class TransactionExports {

    /** Entries read at once: enough to keep the queries few, few enough to keep the memory flat. */
    private static final int PAGE_SIZE = 500;

    private final LedgerService ledger;
    private final PersonalLedgers personalLedgers;
    private final CategoryKeys categoryKeys;
    private final TransactionTemplate snapshot;
    private final int pageSize;

    @Autowired
    TransactionExports(
            LedgerService ledger,
            PersonalLedgers personalLedgers,
            CategoryKeys categoryKeys,
            PlatformTransactionManager transactionManager) {
        this(ledger, personalLedgers, categoryKeys, transactionManager, PAGE_SIZE);
    }

    /** With smaller pages, so a test writes several without recording hundreds of transactions. */
    TransactionExports(
            LedgerService ledger,
            PersonalLedgers personalLedgers,
            CategoryKeys categoryKeys,
            PlatformTransactionManager transactionManager,
            int pageSize) {
        this.ledger = ledger;
        this.personalLedgers = personalLedgers;
        this.categoryKeys = categoryKeys;
        this.pageSize = pageSize;
        // Every page from the same snapshot: an edit committed between two pages would otherwise move
        // a transaction to a page already written, or write it twice, and the rows would no longer
        // add up to the accounts' change.
        this.snapshot = new TransactionTemplate(transactionManager);
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /**
     * What to write, checked before the first byte is sent: once the file has started, a refusal could
     * only cut it short, and the person would get half a file instead of a problem.
     *
     * @param accountId the one account to write the rows of, or null for all of them
     */
    record Export(
            UUID ledgerId,
            LocalDate from,
            LocalDate to,
            @Nullable UUID accountId,
            CsvLanguage language) {

        /** Says the period, and nothing a file name should not hold (ASCII only). */
        String fileName() {
            return "moneytrail-transactions-" + from + "-" + to + ".csv";
        }
    }

    /**
     * Not read-only: ledgerOf opens the ledger of a user who has none yet, as the other endpoints do.
     * The account must be one of the user's own accounts, as for the list's filter: another user's
     * account, a category or the opening balances account is not found.
     */
    @Transactional
    Export prepare(UUID userId, LocalDate from, LocalDate to, @Nullable UUID accountId, CsvLanguage language) {
        if (to.isBefore(from)) {
            throw TransactionException.invalidPeriod(from, to);
        }
        UUID ledgerId = personalLedgers.ledgerOf(userId);
        if (accountId != null) {
            boolean usersAccount = ledger.accounts(ledgerId).stream()
                    .anyMatch(account -> account.id().equals(accountId)
                            && UserAccount.Type.of(account).isPresent());
            if (!usersAccount) {
                throw TransactionException.accountNotFound(accountId);
            }
        }
        return new Export(ledgerId, from, to, accountId, language);
    }

    /**
     * Writes the file, flushing it after each page so the person's download starts at once and the
     * server never holds more than a page. The transaction holds a database connection while the
     * client reads; a client that stops reading is cut off by the server's write timeout.
     */
    void write(Export export, OutputStream out) throws IOException {
        try {
            snapshot.executeWithoutResult(status -> {
                try {
                    writeRows(export, out);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    private void writeRows(Export export, OutputStream out) throws IOException {
        Map<UUID, Account> accounts =
                ledger.accounts(export.ledgerId()).stream().collect(toMap(Account::id, Function.identity()));
        Map<UUID, KnownName> knownNames = categoryKeys.of(accounts.values().stream()
                .filter(TransactionExports::isCategory)
                .map(Account::id)
                .toList());
        Writer writer = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));
        TransactionCsv csv = new TransactionCsv(writer, export.language());
        csv.header();
        UUID accountId = export.accountId();
        // Opening balances post to EQUITY and are never transactions, as in the list.
        EntryFilter filter = new EntryFilter(
                export.ledgerId(),
                export.from(),
                export.to(),
                accountId == null ? Set.of() : Set.of(accountId),
                null,
                Set.of(AccountKind.EQUITY),
                null);
        EntryPosition after = null;
        do {
            EntryPage page = ledger.entries(filter, after, pageSize);
            for (JournalEntry entry : page.entries()) {
                for (ExportRow row : ExportRow.of(entry, accounts, accountId)) {
                    csv.row(row, categoryName(row.categoryId(), accounts, knownNames, export.language()));
                }
            }
            writer.flush();
            after = page.next();
        } while (after != null);
    }

    /** As the app shows it: a known name in the language, a typed one as it was typed. */
    private static String categoryName(
            @Nullable UUID categoryId,
            Map<UUID, Account> accounts,
            Map<UUID, KnownName> knownNames,
            CsvLanguage language) {
        if (categoryId == null) {
            return "";
        }
        KnownName known = knownNames.get(categoryId);
        if (known != null) {
            return language.name(known);
        }
        Account category = accounts.get(categoryId);
        if (category == null) {
            throw new IllegalStateException("Category " + categoryId + " is not in its ledger");
        }
        return category.name();
    }

    private static boolean isCategory(Account account) {
        return account.kind() == AccountKind.EXPENSE || account.kind() == AccountKind.INCOME;
    }
}
