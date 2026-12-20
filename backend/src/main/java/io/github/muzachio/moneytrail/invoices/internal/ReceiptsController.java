package io.github.muzachio.moneytrail.invoices.internal;

import io.github.muzachio.moneytrail.identity.SignedIn;
import io.github.muzachio.moneytrail.shared.Money;
import io.github.muzachio.moneytrail.shared.api.InvoicesApi;
import io.github.muzachio.moneytrail.shared.api.model.NewReceipt;
import io.github.muzachio.moneytrail.shared.api.model.PositiveMoney;
import io.github.muzachio.moneytrail.shared.api.model.ReceiptDocumentType;
import io.github.muzachio.moneytrail.shared.api.model.ReceiptDraft;
import io.github.muzachio.moneytrail.shared.api.model.ReceiptRecording;
import io.github.muzachio.moneytrail.shared.api.model.ReceiptScan;
import io.github.muzachio.moneytrail.shared.api.model.TransactionType;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /v1/invoices} takes the {@code Idempotency-Key} header (api/openapi.yaml), so
 * shared.idempotency runs it once per key, in one transaction with the stored response. The request
 * bodies hold the QR code's text: they are handed to {@link Receipts} and never logged, nor is
 * anything built from them but a {@link Receipt}.
 */
@RestController
class ReceiptsController implements InvoicesApi {

    private final Receipts receipts;

    ReceiptsController(Receipts receipts) {
        this.receipts = receipts;
    }

    @Override
    public ResponseEntity<ReceiptDraft> parseReceipt(ReceiptScan receiptScan) {
        return ResponseEntity.ok(toApi(receipts.draft(SignedIn.userId(), receiptScan.getQrCode())));
    }

    @Override
    public ResponseEntity<io.github.muzachio.moneytrail.shared.api.model.Receipt> createReceipt(
            String idempotencyKey, NewReceipt newReceipt) {
        PositiveMoney amount = newReceipt.getAmount();
        Choice choice = new Choice(
                newReceipt.getAccountId(),
                newReceipt.getCategoryId(),
                newReceipt.getDescription(),
                amount == null ? null : toMoney(amount),
                newReceipt.getOccurredOn());
        StoredReceipt stored = receipts.record(SignedIn.userId(), newReceipt.getQrCode(), choice);
        return ResponseEntity.status(HttpStatus.CREATED).body(toApi(stored));
    }

    @Override
    public ResponseEntity<io.github.muzachio.moneytrail.shared.api.model.Receipt> getReceipt(UUID id) {
        return ResponseEntity.ok(toApi(receipts.find(SignedIn.userId(), id)));
    }

    /**
     * The schema only checks for three capital letters, and {@link Currency} refuses a code it does
     * not know: such a code is not the accounts' currency either. A known one that is not theirs is
     * refused by {@code personal}, with the same code.
     */
    private static Money toMoney(PositiveMoney amount) {
        try {
            return new Money(amount.getAmountMinor(), Currency.getInstance(amount.getCurrency()));
        } catch (IllegalArgumentException unknownCurrency) {
            throw ReceiptException.currencyMismatch(amount.getCurrency());
        }
    }

    private static ReceiptDraft toApi(Draft draft) {
        Receipt receipt = draft.receipt();
        ReceiptDraft body = new ReceiptDraft(
                switch (receipt.type()) {
                    case EXPENSE -> TransactionType.EXPENSE;
                    case INCOME -> TransactionType.INCOME;
                },
                toApi(receipt.total()),
                toApi(receipt.totalTax()),
                receipt.date(),
                draft.description(),
                receipt.merchantTaxId(),
                toApi(receipt.documentType()),
                receipt.documentId(),
                receipt.atcud());
        UUID categoryId = draft.categoryId();
        if (categoryId != null) {
            body.categoryId(categoryId);
        }
        Draft.Recorded recorded = draft.recorded();
        if (recorded != null) {
            body.recorded(new ReceiptRecording(recorded.receiptId(), recorded.transactionId()));
        }
        return body;
    }

    private static io.github.muzachio.moneytrail.shared.api.model.Receipt toApi(StoredReceipt stored) {
        Receipt receipt = stored.receipt();
        return new io.github.muzachio.moneytrail.shared.api.model.Receipt(
                stored.id(),
                stored.transactionId(),
                receipt.merchantTaxId(),
                toApi(receipt.documentType()),
                receipt.documentId(),
                receipt.atcud(),
                receipt.date(),
                toApi(receipt.totalTax()),
                toApi(receipt.total()),
                stored.recordedAt().atOffset(ZoneOffset.UTC));
    }

    private static ReceiptDocumentType toApi(DocumentType type) {
        return switch (type) {
            case INVOICE -> ReceiptDocumentType.FT;
            case SIMPLIFIED_INVOICE -> ReceiptDocumentType.FS;
            case INVOICE_RECEIPT -> ReceiptDocumentType.FR;
            case CREDIT_NOTE -> ReceiptDocumentType.NC;
        };
    }

    private static io.github.muzachio.moneytrail.shared.api.model.Money toApi(Money money) {
        return new io.github.muzachio.moneytrail.shared.api.model.Money(
                money.minor(), money.currency().getCurrencyCode());
    }
}
