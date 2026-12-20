package io.github.muzachio.moneytrail.invoices.internal;

import io.github.muzachio.moneytrail.invoices.internal.Merchants.Merchant;
import io.github.muzachio.moneytrail.personal.NewTransaction;
import io.github.muzachio.moneytrail.personal.PersonalLedgerQueries;
import io.github.muzachio.moneytrail.personal.PersonalTransactions;
import io.github.muzachio.moneytrail.personal.TransactionOrigin;
import io.github.muzachio.moneytrail.personal.TransactionType;
import io.github.muzachio.moneytrail.shared.Money;
import io.github.muzachio.moneytrail.shared.TypedText;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * From a scanned receipt to a transaction (ADR-0019). The QR code's text is read by {@link
 * ReceiptQrParser} every time it arrives, and nothing here keeps, logs or returns it: only the fields
 * of a {@link Receipt} go further, and those never include the buyer's tax ID.
 */
@Service
@Transactional
class Receipts {

    private final ReceiptStore receipts;
    private final Merchants merchants;
    private final PersonalTransactions transactions;
    private final PersonalLedgerQueries ledgers;

    Receipts(
            ReceiptStore receipts,
            Merchants merchants,
            PersonalTransactions transactions,
            PersonalLedgerQueries ledgers) {
        this.receipts = receipts;
        this.merchants = merchants;
        this.transactions = transactions;
        this.ledgers = ledgers;
    }

    /** Writes nothing: what the dialog starts from, and whether the receipt is recorded already. */
    @Transactional(readOnly = true)
    Draft draft(UUID userId, String qrCode) {
        Receipt receipt = ReceiptQrParser.parse(qrCode);
        Optional<Merchant> merchant = merchants.find(userId, receipt.merchantTaxId());
        return new Draft(
                receipt,
                merchant.map(Merchant::name).orElse(receipt.merchantTaxId()),
                suggestedCategory(userId, receipt, merchant),
                recorded(userId, receipt).orElse(null));
    }

    /**
     * Records the transaction through {@code personal}, with the receipt as its origin (ADR-0018),
     * stores the receipt with the transaction's id and remembers the merchant, in one transaction: under
     * {@code Idempotency-Key}, the one that stores the response too. A refusal of {@code personal}'s
     * rolls all of it back. The text is read again rather than trusting a draft, which the client
     * could have changed.
     */
    StoredReceipt record(UUID userId, String qrCode, Choice choice) {
        Receipt receipt = ReceiptQrParser.parse(qrCode);
        receipts.lock(userId, receipt.merchantTaxId(), receipt.documentId());
        Optional<Draft.Recorded> recorded = recorded(userId, receipt);
        if (recorded.isPresent()) {
            throw ReceiptException.alreadyRecorded(recorded.get().transactionId());
        }
        UUID receiptId = receipts.newId();
        UUID transactionId = transactions.record(
                userId,
                transactionOf(receipt, choice),
                new TransactionOrigin(TransactionOrigin.Kind.RECEIPT, receiptId));
        StoredReceipt stored = receipts.save(receiptId, userId, transactionId, receipt);
        // personal stripped the description the same way, and refused it if nothing was left.
        merchants.remember(
                userId,
                receipt.merchantTaxId(),
                TypedText.strip(choice.description()),
                receipt.type() == Receipt.Type.EXPENSE ? choice.categoryId() : null);
        return stored;
    }

    @Transactional(readOnly = true)
    StoredReceipt find(UUID userId, UUID receiptId) {
        return receipts.find(userId, receiptId).orElseThrow(() -> ReceiptException.notFound(receiptId));
    }

    /**
     * The user's recording of the same document of the same merchant whose transaction is still in
     * effect, edited or not. Recording again is refused while there is one, so there is one at most.
     * Another user's receipts are never looked at: telling someone that another person recorded the
     * same receipt would tell them what that person bought.
     */
    private Optional<Draft.Recorded> recorded(UUID userId, Receipt receipt) {
        List<UUID> ids = receipts.idsOf(userId, receipt.merchantTaxId(), receipt.documentId());
        if (ids.isEmpty()) {
            return Optional.empty();
        }
        return transactions.inEffect(userId, TransactionOrigin.Kind.RECEIPT, ids).entrySet().stream()
                .min(Map.Entry.comparingByKey())
                .map(inEffect -> new Draft.Recorded(inEffect.getValue(), inEffect.getKey()));
    }

    /**
     * For an invoice, the category of the user's last invoice from the merchant; for a credit note,
     * money that came back, their Refunds category. Only one they may still use for this type of
     * transaction: archived, it would be refused when saving.
     */
    private @Nullable UUID suggestedCategory(UUID userId, Receipt receipt, Optional<Merchant> merchant) {
        Optional<UUID> ledgerId = ledgers.ledgerOf(userId);
        if (ledgerId.isEmpty()) {
            return null;
        }
        Optional<UUID> candidate = switch (receipt.type()) {
            case EXPENSE -> merchant.flatMap(known -> Optional.ofNullable(known.categoryId()));
            case INCOME -> ledgers.refundsCategory(ledgerId.get());
        };
        TransactionType type = switch (receipt.type()) {
            case EXPENSE -> TransactionType.EXPENSE;
            case INCOME -> TransactionType.INCOME;
        };
        Map<UUID, TransactionType> usable = ledgers.activeCategories(ledgerId.get());
        return candidate.filter(id -> usable.get(id) == type).orElse(null);
    }

    private static NewTransaction transactionOf(Receipt receipt, Choice choice) {
        Money chosenAmount = choice.amount();
        LocalDate chosenDay = choice.occurredOn();
        Money amount = chosenAmount == null ? receipt.total() : chosenAmount;
        LocalDate occurredOn = chosenDay == null ? receipt.date() : chosenDay;
        return switch (receipt.type()) {
            case EXPENSE ->
                new NewTransaction.Expense(
                        choice.categoryId(), choice.accountId(), amount, occurredOn, choice.description());
            case INCOME ->
                new NewTransaction.Income(
                        choice.categoryId(), choice.accountId(), amount, occurredOn, choice.description());
        };
    }
}
