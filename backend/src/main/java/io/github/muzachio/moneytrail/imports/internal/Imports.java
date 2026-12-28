package io.github.muzachio.moneytrail.imports.internal;

import io.github.muzachio.moneytrail.imports.internal.ImportStore.StoredImport;
import io.github.muzachio.moneytrail.personal.PersonalTransactions;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A statement from its upload to its review (ADR-0021). Only the file and its mapping are stored: the
 * rows are read from the file again each time, so what they are compared with is never out of date,
 * and nothing here logs what a file holds.
 */
@Service
@Transactional
class Imports {

    private final ImportStore imports;
    private final Reviews reviews;
    private final PersonalTransactions transactions;

    Imports(ImportStore imports, Reviews reviews, PersonalTransactions transactions) {
        this.imports = imports;
        this.reviews = reviews;
        this.transactions = transactions;
    }

    /** @param rows null until the columns are mapped */
    record Import(
            StoredImport stored,
            Statement statement,
            @Nullable List<ReviewedRow> rows) {}

    /** Already mapped when this account had a file with the same column names before. */
    Import create(UUID userId, UUID accountId, byte[] file) {
        transactions.checkAccount(userId, accountId);
        Statement statement = Statement.read(file);
        ColumnMapping remembered = imports.rememberedMapping(accountId, Hashes.ofColumns(statement.columns()))
                .orElse(null);
        return review(userId, imports.insert(userId, accountId, file, remembered), statement);
    }

    @Transactional(readOnly = true)
    Import find(UUID userId, UUID importId) {
        StoredImport stored = stored(userId, importId);
        return review(userId, stored, Statement.read(stored.content()));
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
        StoredImport stored = stored(userId, importId);
        Statement statement = Statement.read(stored.content());
        ColumnMapping mapping = ColumnMapping.of(statement, columns, dateFormat, decimalSeparator);
        imports.map(importId, mapping);
        imports.rememberMapping(stored.accountId(), Hashes.ofColumns(statement.columns()), mapping);
        return review(
                userId,
                new StoredImport(stored.id(), stored.accountId(), stored.content(), mapping, stored.createdAt()),
                statement);
    }

    void discard(UUID userId, UUID importId) {
        if (!imports.delete(userId, importId)) {
            throw ImportException.notFound(importId);
        }
    }

    private StoredImport stored(UUID userId, UUID importId) {
        return imports.find(userId, importId).orElseThrow(() -> ImportException.notFound(importId));
    }

    private Import review(UUID userId, StoredImport stored, Statement statement) {
        ColumnMapping mapping = stored.mapping();
        return new Import(
                stored,
                statement,
                mapping == null
                        ? null
                        : reviews.review(userId, stored.accountId(), StatementRow.of(statement, mapping)));
    }
}
