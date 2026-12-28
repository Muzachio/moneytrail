package io.github.muzachio.moneytrail.imports.internal;

import io.github.muzachio.moneytrail.identity.SignedIn;
import io.github.muzachio.moneytrail.imports.internal.ColumnMapping.AmountColumns;
import io.github.muzachio.moneytrail.imports.internal.ImportStore.Failure;
import io.github.muzachio.moneytrail.imports.internal.ImportStore.Report;
import io.github.muzachio.moneytrail.imports.internal.ImportStore.StoredImport;
import io.github.muzachio.moneytrail.imports.internal.ReviewedRow.Duplicate;
import io.github.muzachio.moneytrail.personal.AccountMovement;
import io.github.muzachio.moneytrail.personal.TransactionOrigin;
import io.github.muzachio.moneytrail.shared.api.ImportsApi;
import io.github.muzachio.moneytrail.shared.api.model.ImportChoice;
import io.github.muzachio.moneytrail.shared.api.model.ImportConfirmation;
import io.github.muzachio.moneytrail.shared.api.model.ImportDateFormat;
import io.github.muzachio.moneytrail.shared.api.model.ImportDecimalSeparator;
import io.github.muzachio.moneytrail.shared.api.model.ImportEncoding;
import io.github.muzachio.moneytrail.shared.api.model.ImportFailure;
import io.github.muzachio.moneytrail.shared.api.model.ImportLookalike;
import io.github.muzachio.moneytrail.shared.api.model.ImportMapping;
import io.github.muzachio.moneytrail.shared.api.model.ImportReport;
import io.github.muzachio.moneytrail.shared.api.model.ImportRow;
import io.github.muzachio.moneytrail.shared.api.model.ImportRowProblem;
import io.github.muzachio.moneytrail.shared.api.model.ImportRowState;
import io.github.muzachio.moneytrail.shared.api.model.ImportSeparator;
import io.github.muzachio.moneytrail.shared.api.model.ImportSign;
import io.github.muzachio.moneytrail.shared.api.model.ImportStatus;
import io.github.muzachio.moneytrail.shared.api.model.ImportedFile;
import io.github.muzachio.moneytrail.shared.api.model.Money;
import io.github.muzachio.moneytrail.shared.api.model.StatementImport;
import io.github.muzachio.moneytrail.shared.api.model.TransactionOriginKind;
import io.github.muzachio.moneytrail.shared.api.model.TransactionType;
import java.io.IOException;
import java.io.InputStream;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Nothing of a statement's rows is ever logged here, nor put in a problem's message. */
@RestController
class ImportsController implements ImportsApi {

    /** How many rows the person sees as the file has them, to tell the columns apart. */
    private static final int FIRST_ROWS = 5;

    private final Imports imports;

    ImportsController(Imports imports) {
        this.imports = imports;
    }

    @Override
    public ResponseEntity<StatementImport> createImport(UUID accountId, InputStreamResource statementCsv) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(toApi(imports.create(SignedIn.userId(), accountId, read(statementCsv))));
    }

    @Override
    public ResponseEntity<StatementImport> getImport(UUID id) {
        return ResponseEntity.ok(toApi(imports.find(SignedIn.userId(), id)));
    }

    @Override
    public ResponseEntity<Void> discardImport(UUID id) {
        imports.discard(SignedIn.userId(), id);
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<StatementImport> mapImportColumns(UUID id, ImportMapping mapping) {
        ColumnMapping.Columns columns = new ColumnMapping.Columns(
                mapping.getDateColumn(),
                mapping.getDescriptionColumn(),
                amountColumns(mapping),
                mapping.getCategoryColumn());
        ImportDateFormat dateFormat = mapping.getDateFormat();
        ImportDecimalSeparator decimalSeparator = mapping.getDecimalSeparator();
        return ResponseEntity.ok(toApi(imports.map(
                SignedIn.userId(),
                id,
                columns,
                dateFormat == null ? null : DateFormat.valueOf(dateFormat.name()),
                decimalSeparator == null ? null : DecimalSeparator.valueOf(decimalSeparator.name()))));
    }

    /** Recorded after the response: 202, and the app asks for the import until its status changes. */
    @Override
    public ResponseEntity<StatementImport> confirmImport(
            String idempotencyKey, UUID id, ImportConfirmation confirmation) {
        List<RowChoice> choices = confirmation.getRows().stream()
                .map(row -> new RowChoice(row.getLine(), row.getCategoryId(), row.getTransferAccountId()))
                .toList();
        return ResponseEntity.accepted().body(toApi(imports.confirm(SignedIn.userId(), id, choices)));
    }

    /**
     * Stops one byte past the limit, whatever {@code Content-Length} says, so no file is held in memory
     * beyond it. Read here, before the service opens its transaction: a slow upload holds no database
     * connection.
     */
    private static byte[] read(InputStreamResource file) {
        byte[] content;
        try (InputStream in = file.getInputStream()) {
            content = in.readNBytes(Statement.MAX_BYTES + 1);
        } catch (IOException e) {
            throw ImportException.badRequest("The file did not arrive whole.");
        }
        if (content.length > Statement.MAX_BYTES) {
            throw ImportException.fileTooLarge();
        }
        return content;
    }

    private static AmountColumns amountColumns(ImportMapping mapping) {
        Integer amount = mapping.getAmountColumn();
        ImportSign moneyOut = mapping.getMoneyOut();
        Integer debit = mapping.getDebitColumn();
        Integer credit = mapping.getCreditColumn();
        if (amount != null && moneyOut != null && debit == null && credit == null) {
            return new AmountColumns.Signed(amount, ColumnMapping.Sign.valueOf(moneyOut.name()));
        }
        if (amount == null && moneyOut == null && debit != null && credit != null) {
            return new AmountColumns.DebitAndCredit(debit, credit);
        }
        throw ImportException.badRequest(
                "The amount is in amountColumn, with moneyOut, or in debitColumn and creditColumn.");
    }

    private static StatementImport toApi(Imports.Import found) {
        StoredImport stored = found.stored();
        StatementImport body = new StatementImport(
                stored.id(),
                stored.accountId(),
                switch (stored.status()) {
                    case WAITING -> ImportStatus.WAITING;
                    case RECORDING -> ImportStatus.RECORDING;
                    case RECORDED -> ImportStatus.RECORDED;
                    case FAILED -> ImportStatus.FAILED;
                },
                stored.createdAt().atOffset(ZoneOffset.UTC));
        Statement statement = found.statement();
        if (statement != null) {
            body.file(toApi(statement));
            ColumnMapping mapping = stored.mapping();
            if (mapping != null) {
                body.mapping(toApi(mapping));
            }
        }
        List<ReviewedRow> rows = found.rows();
        if (rows != null) {
            body.rows(rows.stream().map(ImportsController::toApi).toList());
        }
        Failure failure = stored.failure();
        if (failure != null) {
            body.failure(new ImportFailure(failure.line(), failure.code()))
                    .choices(stored.choices().stream()
                            .map(ImportsController::toApi)
                            .toList());
        }
        Report report = stored.report();
        if (report != null) {
            body.report(new ImportReport(
                    report.recorded(), report.importedBefore(), report.leftOut(), report.unreadable()));
        }
        return body;
    }

    private static ImportedFile toApi(Statement statement) {
        return new ImportedFile(
                switch (statement.encoding()) {
                    case UTF_8 -> ImportEncoding.UTF_8;
                    case WINDOWS_1252 -> ImportEncoding.WINDOWS_1252;
                },
                switch (statement.separator()) {
                    case SEMICOLON -> ImportSeparator.SEMICOLON;
                    case COMMA -> ImportSeparator.COMMA;
                    case TAB -> ImportSeparator.TAB;
                },
                statement.columns(),
                statement.rows().size(),
                statement.rows().stream()
                        .limit(FIRST_ROWS)
                        .map(CsvRecords.CsvRecord::cells)
                        .toList());
    }

    private static ImportChoice toApi(RowChoice choice) {
        ImportChoice body = new ImportChoice(choice.line());
        UUID categoryId = choice.categoryId();
        if (categoryId != null) {
            body.categoryId(categoryId);
        }
        UUID transferAccountId = choice.transferAccountId();
        if (transferAccountId != null) {
            body.transferAccountId(transferAccountId);
        }
        return body;
    }

    private static ImportMapping toApi(ColumnMapping mapping) {
        ColumnMapping.Columns columns = mapping.columns();
        ImportMapping body = new ImportMapping(columns.date(), columns.description())
                .dateFormat(
                        switch (mapping.dateFormat()) {
                            case DAY_MONTH_YEAR -> ImportDateFormat.DAY_MONTH_YEAR;
                            case MONTH_DAY_YEAR -> ImportDateFormat.MONTH_DAY_YEAR;
                            case YEAR_MONTH_DAY -> ImportDateFormat.YEAR_MONTH_DAY;
                        })
                .decimalSeparator(
                        switch (mapping.decimalSeparator()) {
                            case COMMA -> ImportDecimalSeparator.COMMA;
                            case POINT -> ImportDecimalSeparator.POINT;
                        });
        switch (columns.amount()) {
            case AmountColumns.Signed(int column, ColumnMapping.Sign moneyOut) ->
                body.amountColumn(column)
                        .moneyOut(
                                switch (moneyOut) {
                                    case MINUS -> ImportSign.MINUS;
                                    case PLUS -> ImportSign.PLUS;
                                });
            case AmountColumns.DebitAndCredit(int debit, int credit) ->
                body.debitColumn(debit).creditColumn(credit);
        }
        Integer category = columns.category();
        if (category != null) {
            body.categoryColumn(category);
        }
        return body;
    }

    private static ImportRow toApi(ReviewedRow reviewed) {
        return switch (reviewed) {
            case ReviewedRow.Unreadable(int line, StatementRow.Problem problem) ->
                new ImportRow(line, ImportRowState.UNREADABLE).problem(toApi(problem));
            case ReviewedRow.Readable readable -> {
                StatementRow.Read row = readable.row();
                UUID categoryId = readable.categoryId();
                Duplicate duplicate = readable.duplicate();
                ImportRow body = new ImportRow(row.line(), stateOf(duplicate))
                        .occurredOn(row.occurredOn())
                        .description(row.description())
                        .type(
                                switch (row.type()) {
                                    case EXPENSE -> TransactionType.EXPENSE;
                                    case INCOME -> TransactionType.INCOME;
                                    case TRANSFER -> TransactionType.TRANSFER;
                                })
                        .amount(new Money(
                                row.amount().minor(), row.amount().currency().getCurrencyCode()));
                if (categoryId != null) {
                    body.categoryId(categoryId);
                }
                if (duplicate instanceof Duplicate.LooksRecorded(AccountMovement as)) {
                    body.looksLike(toApi(as));
                }
                yield body;
            }
        };
    }

    private static ImportRowState stateOf(Duplicate duplicate) {
        return switch (duplicate) {
            case Duplicate.None _ -> ImportRowState.NEW;
            case Duplicate.ImportedBefore _ -> ImportRowState.IMPORTED_BEFORE;
            case Duplicate.LooksRecorded _ -> ImportRowState.LOOKS_RECORDED;
        };
    }

    private static ImportLookalike toApi(AccountMovement movement) {
        ImportLookalike body =
                new ImportLookalike(movement.transactionId(), movement.occurredOn(), movement.description());
        TransactionOrigin.Kind origin = movement.origin();
        if (origin != null) {
            body.originKind(
                    switch (origin) {
                        case RECEIPT -> TransactionOriginKind.RECEIPT;
                        case RECURRING_RULE -> TransactionOriginKind.RECURRING_RULE;
                        case IMPORT -> TransactionOriginKind.IMPORT;
                    });
        }
        return body;
    }

    private static ImportRowProblem toApi(StatementRow.Problem problem) {
        return switch (problem) {
            case COLUMNS -> ImportRowProblem.COLUMNS;
            case DATE -> ImportRowProblem.DATE;
            case DESCRIPTION -> ImportRowProblem.DESCRIPTION;
            case AMOUNT -> ImportRowProblem.AMOUNT;
            case ZERO_AMOUNT -> ImportRowProblem.ZERO_AMOUNT;
        };
    }
}
