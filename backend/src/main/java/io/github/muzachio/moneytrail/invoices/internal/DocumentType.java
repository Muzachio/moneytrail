package io.github.muzachio.moneytrail.invoices.internal;

import java.util.Arrays;
import java.util.Optional;

/**
 * The documents a receipt may be (field D), with the SAF-T codes the QR code uses. Any other code
 * (a debit note, a receipt for an invoice that already was one, a transport document) is refused:
 * recording it would count a purchase twice or one that never happened (ADR-0019).
 */
enum DocumentType {
    INVOICE("FT", Receipt.Type.EXPENSE),
    SIMPLIFIED_INVOICE("FS", Receipt.Type.EXPENSE),
    INVOICE_RECEIPT("FR", Receipt.Type.EXPENSE),
    // Money that came back, so an income.
    CREDIT_NOTE("NC", Receipt.Type.INCOME);

    private final String code;
    private final Receipt.Type type;

    DocumentType(String code, Receipt.Type type) {
        this.code = code;
        this.type = type;
    }

    String code() {
        return code;
    }

    Receipt.Type type() {
        return type;
    }

    static Optional<DocumentType> ofCode(String code) {
        return Arrays.stream(values()).filter(type -> type.code.equals(code)).findFirst();
    }
}
