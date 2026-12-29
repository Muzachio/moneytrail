package io.github.muzachio.moneytrail.imports.internal;

import io.github.muzachio.moneytrail.imports.internal.ImportStore.Failure;
import io.github.muzachio.moneytrail.imports.internal.ImportStore.Report;
import io.github.muzachio.moneytrail.imports.internal.ImportStore.Status;
import io.github.muzachio.moneytrail.imports.internal.ImportStore.StoredImport;
import io.github.muzachio.moneytrail.personal.NewTransaction;
import io.github.muzachio.moneytrail.personal.PersonalTransactions;
import io.github.muzachio.moneytrail.personal.TransactionOrigin;
import io.github.muzachio.moneytrail.personal.TransactionsRefusedException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Records a confirmed import, after its request was answered (ADR-0021): every chosen row through
 * {@code personal}, their hashes, the report and the file's deletion in one transaction, so a
 * statement is in the account whole or not at all.
 */
@Component
class ConfirmedImports {

    private static final Logger log = LoggerFactory.getLogger(ConfirmedImports.class);

    private final ImportStore imports;
    private final PersonalTransactions transactions;
    private final TransactionTemplate ownTransaction;

    ConfirmedImports(
            ImportStore imports, PersonalTransactions transactions, PlatformTransactionManager transactionManager) {
        this.imports = imports;
        this.transactions = transactions;
        this.ownTransaction = new TransactionTemplate(transactionManager);
        ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Delivered at least once. A second delivery finds the import recorded, or gone, and does nothing;
     * one that comes while the first still runs waits for its lock, and then finds the same.
     *
     * <p>A refusal is the person's to fix, so it completes the event and is written here, in the
     * listener's transaction: it marked the one that was recording for rollback. Anything else is
     * thrown, and the hourly job of shared.events delivers the event again.
     */
    @ApplicationModuleListener
    public void on(ImportConfirmed event) {
        UUID importId = event.importId();
        record(importId).ifPresent(failure -> {
            imports.fail(importId, failure);
            log.info("Import {} was not recorded: a row was refused with {}", importId, failure.code());
        });
    }

    /** @return why nothing was recorded, when a row was refused */
    private Optional<Failure> record(UUID importId) {
        return Optional.ofNullable(ownTransaction.execute(status -> {
            Optional<StoredImport> confirmed =
                    imports.lock(importId).filter(found -> found.status() == Status.RECORDING);
            if (confirmed.isEmpty()) {
                return null;
            }
            Failure failure = record(confirmed.get());
            if (failure != null) {
                status.setRollbackOnly();
            }
            return failure;
        }));
    }

    private @Nullable Failure record(StoredImport confirmed) {
        UUID accountId = confirmed.accountId();
        // Two imports of one account may hold the same row: the second reads what the first recorded.
        imports.lockAccount(accountId);
        List<StatementRow> rows = StatementRow.of(Statement.read(confirmed.file()), confirmed.confirmedMapping());
        List<StatementRow.Read> readable = StatementRow.readable(rows);
        List<String> hashes = Hashes.ofRows(readable);
        Map<String, UUID> importedBefore = imports.importedRows(accountId, hashes);
        Map<Integer, RowChoice> choices =
                confirmed.choices().stream().collect(Collectors.toMap(RowChoice::line, Function.identity()));

        List<Chosen> chosen = new ArrayList<>();
        int skipped = 0;
        for (int i = 0; i < readable.size(); i++) {
            StatementRow.Read row = readable.get(i);
            if (importedBefore.containsKey(hashes.get(i))) {
                skipped++;
                continue;
            }
            RowChoice choice = choices.get(row.line());
            if (choice == null) {
                continue;
            }
            chosen.add(new Chosen(row, hashes.get(i), choice));
        }
        // Most banks list the newest first. Recorded from the oldest on, the rows of one day come in the
        // app's list, which breaks ties by when they were recorded, in the bank's order.
        if (newestFirst(readable)) {
            chosen = chosen.reversed();
        }

        List<UUID> recorded;
        try {
            recorded = transactions.recordAll(
                    confirmed.userId(),
                    chosen.stream().map(row -> row.on(accountId)).toList(),
                    new TransactionOrigin(TransactionOrigin.Kind.IMPORT, confirmed.id()));
        } catch (TransactionsRefusedException refusal) {
            return new Failure(chosen.get(refusal.index()).row().line(), refusal.code());
        }
        imports.saveImportedRows(
                confirmed.id(), accountId, chosen.stream().map(Chosen::hash).toList(), recorded);
        imports.rememberCategories(confirmed.userId(), categoriesOf(chosen));
        imports.recorded(
                confirmed.id(),
                new Report(
                        recorded.size(),
                        skipped,
                        readable.size() - skipped - recorded.size(),
                        rows.size() - readable.size()));
        return null;
    }

    private record Chosen(StatementRow.Read row, String hash, RowChoice choice) {

        NewTransaction on(UUID accountId) {
            return choice.on(row, accountId);
        }
    }

    private static boolean newestFirst(List<StatementRow.Read> rows) {
        return rows.size() > 1
                && rows.getFirst().occurredOn().isAfter(rows.getLast().occurredOn());
    }

    /** By the description's hash. Of two categories for one description, the later transaction's. */
    private static Map<String, UUID> categoriesOf(List<Chosen> chosen) {
        Map<String, UUID> categories = new HashMap<>();
        for (Chosen each : chosen) {
            UUID categoryId = each.choice().categoryId();
            if (categoryId != null) {
                categories.put(Hashes.ofDescription(each.row().description()), categoryId);
            }
        }
        return categories;
    }
}
