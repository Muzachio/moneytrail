package io.github.muzachio.moneytrail.personal.internal;

import io.github.muzachio.moneytrail.identity.SignedIn;
import io.github.muzachio.moneytrail.personal.TransactionOrigin;
import io.github.muzachio.moneytrail.shared.Money;
import io.github.muzachio.moneytrail.shared.api.TransactionsApi;
import io.github.muzachio.moneytrail.shared.api.model.GroupEntryType;
import io.github.muzachio.moneytrail.shared.api.model.Language;
import io.github.muzachio.moneytrail.shared.api.model.MonthSummary;
import io.github.muzachio.moneytrail.shared.api.model.NewTransaction;
import io.github.muzachio.moneytrail.shared.api.model.PositiveMoney;
import io.github.muzachio.moneytrail.shared.api.model.TrailAction;
import io.github.muzachio.moneytrail.shared.api.model.TrailStep;
import io.github.muzachio.moneytrail.shared.api.model.Transaction;
import io.github.muzachio.moneytrail.shared.api.model.TransactionAccountChange;
import io.github.muzachio.moneytrail.shared.api.model.TransactionDetail;
import io.github.muzachio.moneytrail.shared.api.model.TransactionGroupLink;
import io.github.muzachio.moneytrail.shared.api.model.TransactionOriginKind;
import io.github.muzachio.moneytrail.shared.api.model.TransactionReversal;
import io.github.muzachio.moneytrail.shared.api.model.TransactionType;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/**
 * The {@code POST}s take the {@code Idempotency-Key} header (api/openapi.yaml), so
 * shared.idempotency runs each of them once per key, in one transaction with the stored response.
 */
@RestController
class TransactionsController implements TransactionsApi {

    private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final Transactions transactions;
    private final TransactionExports exports;

    TransactionsController(Transactions transactions, TransactionExports exports) {
        this.transactions = transactions;
        this.exports = exports;
    }

    @Override
    public ResponseEntity<Transaction> createTransaction(String idempotencyKey, NewTransaction newTransaction) {
        UserTransaction recorded = transactions.record(SignedIn.userId(), toMovement(newTransaction));
        return ResponseEntity.status(HttpStatus.CREATED).body(toApi(recorded));
    }

    /**
     * The schema has already checked the month's format, the cursor's length and the limit's range.
     * A month left out is the current one where the app's users live (Europe/Lisbon), not the
     * server's, which runs in UTC.
     */
    @Override
    public ResponseEntity<io.github.muzachio.moneytrail.shared.api.model.TransactionPage> listTransactions(
            @Nullable String month,
            @Nullable TransactionType type,
            @Nullable UUID accountId,
            @Nullable UUID categoryId,
            @Nullable String q,
            @Nullable String cursor,
            Integer limit) {
        TransactionFilter filter = new TransactionFilter(
                month == null ? YearMonth.now(PersonalLedgers.TIME_ZONE) : YearMonth.parse(month),
                type == null ? null : toType(type),
                accountId,
                categoryId,
                q == null || q.isBlank() ? null : q.strip());
        return ResponseEntity.ok(toApi(transactions.list(SignedIn.userId(), filter, cursor, limit)));
    }

    /**
     * The period and the account are checked here, in the request; the file is written afterwards,
     * while it is sent (Spring MVC runs the body on its task executor). The user is read here too,
     * since the security context belongs to the request's thread.
     */
    @Override
    public ResponseEntity<StreamingResponseBody> exportTransactions(
            LocalDate from, LocalDate to, @Nullable UUID accountId, Language language) {
        TransactionExports.Export export = exports.prepare(SignedIn.userId(), from, to, accountId, toCsv(language));
        return ResponseEntity.ok()
                .contentType(CSV)
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(export.fileName())
                                .build()
                                .toString())
                .body(out -> exports.write(export, out));
    }

    @Override
    public ResponseEntity<TransactionDetail> getTransaction(UUID id) {
        return ResponseEntity.ok(toApi(transactions.find(SignedIn.userId(), id)));
    }

    @Override
    public ResponseEntity<TransactionDetail> reverseTransaction(
            String idempotencyKey, UUID id, @Nullable TransactionReversal transactionReversal) {
        NewTransaction replacement = transactionReversal == null ? null : transactionReversal.getReplacement();
        Movement correction = replacement == null ? null : toMovement(replacement);
        return ResponseEntity.ok(toApi(transactions.reverse(SignedIn.userId(), id, correction)));
    }

    @Override
    public ResponseEntity<TransactionDetail> changeTransactionAccount(
            String idempotencyKey, UUID id, TransactionAccountChange transactionAccountChange) {
        return ResponseEntity.ok(
                toApi(transactions.changeAccount(SignedIn.userId(), id, transactionAccountChange.getAccountId())));
    }

    /**
     * The schema cannot say which properties each type takes, so this does; a property of another
     * type is refused rather than ignored, as it most likely means the client sent the wrong type.
     */
    private static Movement toMovement(NewTransaction body) {
        Money amount = toMoney(body.getAmount());
        UUID categoryId = body.getCategoryId();
        UUID accountId = body.getAccountId();
        UUID fromAccountId = body.getFromAccountId();
        UUID toAccountId = body.getToAccountId();
        return switch (body.getType()) {
            case EXPENSE, INCOME -> {
                if (fromAccountId != null || toAccountId != null) {
                    throw TransactionException.badRequest(
                            "An expense or an income takes categoryId and accountId, not fromAccountId or toAccountId.");
                }
                if (categoryId == null || accountId == null) {
                    throw TransactionException.badRequest(
                            "An expense or an income needs a categoryId and an accountId.");
                }
                yield body.getType() == TransactionType.EXPENSE
                        ? new Movement.Expense(
                                categoryId, accountId, amount, body.getOccurredOn(), body.getDescription())
                        : new Movement.Income(
                                categoryId, accountId, amount, body.getOccurredOn(), body.getDescription());
            }
            case TRANSFER -> {
                if (categoryId != null || accountId != null) {
                    throw TransactionException.badRequest(
                            "A transfer takes fromAccountId and toAccountId, not categoryId or accountId.");
                }
                if (fromAccountId == null || toAccountId == null) {
                    throw TransactionException.badRequest("A transfer needs a fromAccountId and a toAccountId.");
                }
                yield new Movement.Transfer(
                        fromAccountId, toAccountId, amount, body.getOccurredOn(), body.getDescription());
            }
        };
    }

    /**
     * The schema only checks for three capital letters, and {@link Currency} refuses a code it does
     * not know: such a code is not the accounts' currency either.
     */
    private static Money toMoney(PositiveMoney amount) {
        try {
            return new Money(amount.getAmountMinor(), Currency.getInstance(amount.getCurrency()));
        } catch (IllegalArgumentException unknownCurrency) {
            throw TransactionException.currencyMismatch(amount.getCurrency());
        }
    }

    private static io.github.muzachio.moneytrail.shared.api.model.TransactionPage toApi(TransactionPage page) {
        TransactionPage.Summary summary = page.summary();
        var body = new io.github.muzachio.moneytrail.shared.api.model.TransactionPage(
                page.month().toString(),
                new MonthSummary(
                        summary.count(), toApi(summary.income()), toApi(summary.spending()), toApi(summary.net())),
                page.items().stream().map(TransactionsController::toApi).toList());
        String nextCursor = page.nextCursor();
        if (nextCursor != null) {
            body.nextCursor(nextCursor);
        }
        return body;
    }

    private static TransactionDetail toApi(TransactionHistory history) {
        TransactionDetail body = new TransactionDetail(
                toApi(history.transaction()),
                history.postings().stream()
                        .map(posting -> new io.github.muzachio.moneytrail.shared.api.model.Posting(
                                posting.accountId(), toApi(posting.amount())))
                        .toList(),
                history.trail().stream().map(TransactionsController::toApi).toList());
        UUID currentId = history.currentId();
        if (currentId != null) {
            body.currentId(currentId);
        }
        return body;
    }

    private static TrailStep toApi(TransactionHistory.Step step) {
        TrailStep body = new TrailStep(
                step.entryId(),
                switch (step.action()) {
                    case RECORDED -> TrailAction.RECORDED;
                    case REVERSED -> TrailAction.REVERSED;
                    case CORRECTED -> TrailAction.CORRECTED;
                },
                toApi(step.type()),
                toApi(step.amount()),
                step.recordedAt().atOffset(ZoneOffset.UTC));
        UUID reversesEntryId = step.reversesEntryId();
        if (reversesEntryId != null) {
            body.reversesEntryId(reversesEntryId);
        }
        return body;
    }

    private static Transaction toApi(UserTransaction transaction) {
        Transaction body = new Transaction(
                transaction.id(),
                toApi(transaction.type()),
                toApi(transaction.amount()),
                transaction.occurredOn(),
                transaction.description(),
                transaction.recordedAt().atOffset(ZoneOffset.UTC),
                transaction.edited(),
                transaction.reversed());
        UUID categoryId = transaction.categoryId();
        UUID accountId = transaction.accountId();
        UUID fromAccountId = transaction.fromAccountId();
        UUID toAccountId = transaction.toAccountId();
        if (categoryId != null) {
            body.categoryId(categoryId);
        }
        if (accountId != null) {
            body.accountId(accountId);
        }
        if (fromAccountId != null) {
            body.fromAccountId(fromAccountId);
        }
        if (toAccountId != null) {
            body.toAccountId(toAccountId);
        }
        UserTransaction.GroupLink group = transaction.group();
        if (group != null) {
            TransactionGroupLink link = new TransactionGroupLink(
                    group.groupId(),
                    group.groupAccountId(),
                    group.groupEntryId(),
                    switch (group.type()) {
                        case EXPENSE -> GroupEntryType.EXPENSE;
                        case SETTLEMENT -> GroupEntryType.SETTLEMENT;
                    });
            Money paid = transaction.paid();
            if (paid != null) {
                link.paid(toApi(paid));
            }
            body.group(link);
        }
        TransactionOrigin origin = transaction.origin();
        if (origin != null) {
            body.origin(new io.github.muzachio.moneytrail.shared.api.model.TransactionOrigin(
                    switch (origin.kind()) {
                        case RECEIPT -> TransactionOriginKind.RECEIPT;
                        case RECURRING_RULE -> TransactionOriginKind.RECURRING_RULE;
                        case IMPORT -> TransactionOriginKind.IMPORT;
                    },
                    origin.sourceId()));
        }
        return body;
    }

    private static UserTransaction.Type toType(TransactionType type) {
        return switch (type) {
            case EXPENSE -> UserTransaction.Type.EXPENSE;
            case INCOME -> UserTransaction.Type.INCOME;
            case TRANSFER -> UserTransaction.Type.TRANSFER;
        };
    }

    private static CsvLanguage toCsv(Language language) {
        return switch (language) {
            case EN -> CsvLanguage.ENGLISH;
            case PT_PT -> CsvLanguage.PORTUGUESE;
        };
    }

    private static TransactionType toApi(UserTransaction.Type type) {
        return switch (type) {
            case EXPENSE -> TransactionType.EXPENSE;
            case INCOME -> TransactionType.INCOME;
            case TRANSFER -> TransactionType.TRANSFER;
        };
    }

    private static io.github.muzachio.moneytrail.shared.api.model.Money toApi(Money money) {
        return new io.github.muzachio.moneytrail.shared.api.model.Money(
                money.minor(), money.currency().getCurrencyCode());
    }
}
