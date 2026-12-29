package io.github.muzachio.moneytrail.imports.internal;

import static java.util.stream.Collectors.toMap;

import io.github.muzachio.moneytrail.imports.internal.ImportStore.StoredImport;
import io.github.muzachio.moneytrail.personal.PersonalTransactions;
import io.github.muzachio.moneytrail.personal.TransactionType;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A statement from its upload to its confirmation (ADR-0021); {@link ConfirmedImports} records it.
 * Only the file, its mapping and the choices are stored: the rows are read from the file again each
 * time, so what they are compared with is never out of date, and nothing here logs what a file holds.
 */
@Service
@Transactional
class Imports {

    private final ImportStore imports;
    private final Reviews reviews;
    private final PersonalTransactions transactions;
    private final ApplicationEventPublisher events;

    Imports(ImportStore imports, Reviews reviews, PersonalTransactions transactions, ApplicationEventPublisher events) {
        this.imports = imports;
        this.reviews = reviews;
        this.transactions = transactions;
        this.events = events;
    }

    /**
     * @param statement the file as read, only while the import waits for the person
     * @param rows null until the columns are mapped
     */
    record Import(
            StoredImport stored,
            @Nullable Statement statement,
            @Nullable List<ReviewedRow> rows) {}

    /** Already mapped when this account had a file with the same column names before. */
    Import create(UUID userId, UUID accountId, byte[] file) {
        transactions.checkAccount(userId, accountId);
        Statement statement = Statement.read(file);
        ColumnMapping remembered = imports.rememberedMapping(accountId, Hashes.ofColumns(statement.columns()))
                .orElse(null);
        return review(imports.insert(userId, accountId, file, remembered), statement);
    }

    /** While it is recorded, and after, the file is not read: the app asks again and again until it ends. */
    @Transactional(readOnly = true)
    Import find(UUID userId, UUID importId) {
        StoredImport stored = imports.find(userId, importId).orElseThrow(() -> ImportException.notFound(importId));
        return stored.waiting() ? review(stored, Statement.read(stored.file())) : new Import(stored, null, null);
    }

    /**
     * Remembered at once, not when the import is confirmed: a person who maps a new bank's columns and
     * then uploads a longer period instead has said what they hold all the same.
     */
    Import map(
            UUID userId,
            UUID importId,
            ColumnMapping.Columns columns,
            @Nullable DateFormat dateFormat,
            @Nullable DecimalSeparator decimalSeparator) {
        StoredImport stored = lockWaiting(userId, importId);
        Statement statement = Statement.read(stored.file());
        ColumnMapping mapping = ColumnMapping.of(statement, columns, dateFormat, decimalSeparator);
        imports.map(importId, mapping);
        imports.rememberMapping(stored.accountId(), Hashes.ofColumns(statement.columns()), mapping);
        return find(userId, importId);
    }

    /**
     * Stores the choices and leaves the recording to the listener. What {@code personal} would refuse is
     * refused here already, so the person learns it at once and nothing changes; the listener refuses
     * only what was archived in between. Under {@code Idempotency-Key}, in the transaction that stores
     * the response.
     *
     * <p>A chosen row that an earlier import recorded is not an error: the review may be older than
     * that import, and the listener skips the row.
     */
    Import confirm(UUID userId, UUID importId, List<RowChoice> choices) {
        StoredImport stored = lockWaiting(userId, importId);
        ColumnMapping mapping = stored.mapping();
        if (mapping == null) {
            throw ImportException.notMapped();
        }
        Map<Integer, StatementRow.Read> rows =
                StatementRow.readable(StatementRow.of(Statement.read(stored.file()), mapping)).stream()
                        .collect(toMap(StatementRow.Read::line, Function.identity()));
        Set<Integer> lines = new HashSet<>();
        Set<Target> checked = new HashSet<>();
        for (RowChoice choice : choices) {
            if (!lines.add(choice.line())) {
                throw ImportException.badRequest("Line " + choice.line() + " is there twice.");
            }
            StatementRow.Read row = rows.get(choice.line());
            if (row == null) {
                throw ImportException.rowNotFound(choice.line());
            }
            // Thousands of rows go to a few categories and accounts: each is checked once.
            if (checked.add(new Target(row.type(), choice.categoryId(), choice.transferAccountId()))) {
                transactions.check(userId, choice.on(row, stored.accountId()), Set.of());
            }
        }
        imports.confirm(importId, choices);
        events.publishEvent(new ImportConfirmed(importId));
        return find(userId, importId);
    }

    private record Target(
            TransactionType direction,
            @Nullable UUID categoryId,
            @Nullable UUID transferAccountId) {}

    void discard(UUID userId, UUID importId) {
        lockWaiting(userId, importId);
        imports.delete(importId);
    }

    /** Locked, so that of two requests at once the second sees what the first one did. */
    private StoredImport lockWaiting(UUID userId, UUID importId) {
        StoredImport stored = imports.lock(userId, importId).orElseThrow(() -> ImportException.notFound(importId));
        if (!stored.waiting()) {
            throw ImportException.alreadyConfirmed(importId);
        }
        return stored;
    }

    private Import review(StoredImport stored, Statement statement) {
        ColumnMapping mapping = stored.mapping();
        return new Import(
                stored,
                statement,
                mapping == null
                        ? null
                        : reviews.review(stored.userId(), stored.accountId(), StatementRow.of(statement, mapping)));
    }
}
