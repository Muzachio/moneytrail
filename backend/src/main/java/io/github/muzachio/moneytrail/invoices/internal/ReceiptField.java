package io.github.muzachio.moneytrail.invoices.internal;

import java.util.Arrays;
import java.util.Optional;

/**
 * The fields of the AT's QR code specification that the parser reads (ADR-0019), by their letter.
 * Every other field is ignored, and so has no constant here: above all the buyer's tax ID and
 * country (B and C), but also the tax bases by rate and region, stamp duty, withholding, the hash
 * characters, the certificate and the free text.
 */
enum ReceiptField {
    MERCHANT_TAX_ID("A", "the merchant's tax ID"),
    DOCUMENT_TYPE("D", "the document type"),
    DOCUMENT_STATUS("E", "the document status"),
    DATE("F", "the date"),
    DOCUMENT_ID("G", "the document id"),
    ATCUD("H", "the ATCUD"),
    TOTAL_TAX("N", "the total tax"),
    TOTAL("O", "the total");

    private final String letter;
    private final String meaning;

    ReceiptField(String letter, String meaning) {
        this.letter = letter;
        this.meaning = meaning;
    }

    String letter() {
        return letter;
    }

    /** How an error names the field, such as {@code O (the total)}. */
    String label() {
        return letter + " (" + meaning + ")";
    }

    static Optional<ReceiptField> ofLetter(String letter) {
        return Arrays.stream(values())
                .filter(field -> field.letter.equals(letter))
                .findFirst();
    }
}
