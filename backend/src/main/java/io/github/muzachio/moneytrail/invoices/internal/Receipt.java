package io.github.muzachio.moneytrail.invoices.internal;

import io.github.muzachio.moneytrail.shared.Money;
import java.time.LocalDate;

/**
 * What the app keeps from a receipt's QR code, once checked (ADR-0019). There is deliberately no
 * room for the buyer's tax ID or country (fields B and C): the parser drops them before anything
 * is built, so they cannot reach a field, {@code toString}, a log line or a response.
 *
 * @param merchantTaxId field A, nine digits with a valid check digit
 * @param documentType field D
 * @param date field F
 * @param documentId field G, such as {@code FT A/123}: unique within its merchant
 * @param atcud field H, kept as the code gave it
 * @param totalTax field N, zero or more
 * @param total field O, tax included, above zero
 */
record Receipt(
        String merchantTaxId,
        DocumentType documentType,
        LocalDate date,
        String documentId,
        String atcud,
        Money totalTax,
        Money total) {

    enum Type {
        EXPENSE,
        INCOME
    }

    /** Whether the receipt becomes an expense or an income of its total. */
    Type type() {
        return documentType.type();
    }
}
