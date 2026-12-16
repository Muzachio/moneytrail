package io.github.muzachio.moneytrail.invoices.internal;

import io.github.muzachio.moneytrail.shared.DomainException;
import org.springframework.http.HttpStatus;

/**
 * A text that is not a receipt the app records. The message names the field, never its value: the
 * QR text is never logged (ADR-0019), and a message that quoted it could carry the buyer's tax ID.
 */
final class ReceiptQrException extends DomainException {

    private ReceiptQrException(String code, String message) {
        super(HttpStatus.UNPROCESSABLE_CONTENT, code, message);
    }

    static ReceiptQrException unreadable() {
        return new ReceiptQrException(
                "receipt_qr_unreadable",
                "The text is not a receipt's QR code: it is not made of fields such as A:value.");
    }

    static ReceiptQrException fieldMissing(ReceiptField field) {
        return new ReceiptQrException("receipt_qr_field_missing", "Field " + field.label() + " is missing.");
    }

    static ReceiptQrException fieldMalformed(ReceiptField field) {
        return new ReceiptQrException("receipt_qr_field_malformed", "Field " + field.label() + " is malformed.");
    }

    static ReceiptQrException merchantTaxIdInvalid() {
        return new ReceiptQrException(
                "receipt_qr_merchant_tax_id_invalid",
                "Field " + ReceiptField.MERCHANT_TAX_ID.label() + " does not have a valid check digit.");
    }

    static ReceiptQrException documentTypeNotSupported() {
        return new ReceiptQrException(
                "receipt_qr_document_type_not_supported",
                "Field " + ReceiptField.DOCUMENT_TYPE.label()
                        + " is not an invoice, a simplified invoice, an invoice-receipt or a credit note.");
    }

    static ReceiptQrException documentNotNormal() {
        return new ReceiptQrException(
                "receipt_qr_document_not_normal",
                "Field " + ReceiptField.DOCUMENT_STATUS.label() + " says the document is not a normal one (N).");
    }

    static ReceiptQrException totalNotAboveZero() {
        return new ReceiptQrException(
                "receipt_qr_total_not_above_zero", "Field " + ReceiptField.TOTAL.label() + " is not above zero.");
    }
}
