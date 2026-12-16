package io.github.muzachio.moneytrail.invoices.internal;

import static io.github.muzachio.moneytrail.invoices.internal.ReceiptField.ATCUD;
import static io.github.muzachio.moneytrail.invoices.internal.ReceiptField.DATE;
import static io.github.muzachio.moneytrail.invoices.internal.ReceiptField.DOCUMENT_ID;
import static io.github.muzachio.moneytrail.invoices.internal.ReceiptField.DOCUMENT_STATUS;
import static io.github.muzachio.moneytrail.invoices.internal.ReceiptField.DOCUMENT_TYPE;
import static io.github.muzachio.moneytrail.invoices.internal.ReceiptField.MERCHANT_TAX_ID;
import static io.github.muzachio.moneytrail.invoices.internal.ReceiptField.TOTAL;
import static io.github.muzachio.moneytrail.invoices.internal.ReceiptField.TOTAL_TAX;

import io.github.muzachio.moneytrail.shared.Money;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Currency;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

/**
 * Reads the text of the QR code on a Portuguese invoice ({@code A:500000000*B:...*O:12.50}, the
 * AT's specification) into a {@link Receipt} (ADR-0019). Fields come in any order, separated by
 * {@code *}, each a letter, a colon and a value; the ones the app does not use are dropped as they
 * are met, so the buyer's tax ID and country (B and C) are never held anywhere. A text that is not
 * a receipt the app records throws {@link ReceiptQrException}, and nothing else is ever thrown.
 */
final class ReceiptQrParser {

    /** The code is Portuguese, and so is the personal ledger's currency until M4. */
    static final Currency EUR = Currency.getInstance("EUR");

    /** The longest field G (document id) and H (ATCUD) the specification allows. */
    static final int DOCUMENT_ID_MAX_LENGTH = 60;

    static final int ATCUD_MAX_LENGTH = 70;

    /**
     * The longest amount the specification allows, point included. Sixteen digits times 100 stay far
     * below {@code Long.MAX_VALUE}, so an amount never overflows.
     */
    static final int AMOUNT_MAX_LENGTH = 16;

    private static final int TAX_ID_LENGTH = 9;

    private ReceiptQrParser() {}

    static Receipt parse(String text) {
        Map<ReceiptField, String> fields = read(text);

        String merchantTaxId = merchantTaxId(required(fields, MERCHANT_TAX_ID));
        DocumentType documentType = DocumentType.ofCode(required(fields, DOCUMENT_TYPE))
                .orElseThrow(ReceiptQrException::documentTypeNotSupported);
        if (!required(fields, DOCUMENT_STATUS).equals("N")) {
            throw ReceiptQrException.documentNotNormal();
        }
        LocalDate date = date(required(fields, DATE));
        String documentId = text(fields, DOCUMENT_ID, DOCUMENT_ID_MAX_LENGTH);
        String atcud = text(fields, ATCUD, ATCUD_MAX_LENGTH);
        long totalTax = minorUnits(fields, TOTAL_TAX);
        long total = minorUnits(fields, TOTAL);
        if (total == 0) {
            throw ReceiptQrException.totalNotAboveZero();
        }
        return new Receipt(
                merchantTaxId, documentType, date, documentId, atcud, new Money(totalTax, EUR), new Money(total, EUR));
    }

    /**
     * Keeps the value of each field the parser reads. Any other field is skipped without its value
     * being looked at or kept, the buyer's tax ID and country included.
     */
    private static Map<ReceiptField, String> read(String text) {
        // A scanner may add a line break at the end; no value starts or ends with a space.
        String content = text.strip();
        if (content.isEmpty()) {
            throw ReceiptQrException.unreadable();
        }
        Map<ReceiptField, String> fields = new EnumMap<>(ReceiptField.class);
        for (String part : content.split("\\*", -1)) {
            if (part.isEmpty()) {
                continue;
            }
            int colon = part.indexOf(':');
            if (colon <= 0) {
                throw ReceiptQrException.unreadable();
            }
            Optional<ReceiptField> field = ReceiptField.ofLetter(part.substring(0, colon));
            // A field the parser reads, given twice, could mean either value.
            if (field.isPresent() && fields.putIfAbsent(field.get(), part.substring(colon + 1)) != null) {
                throw ReceiptQrException.fieldMalformed(field.get());
            }
        }
        if (fields.isEmpty()) {
            throw ReceiptQrException.unreadable();
        }
        return fields;
    }

    private static String required(Map<ReceiptField, String> fields, ReceiptField field) {
        String value = fields.get(field);
        if (value == null) {
            throw ReceiptQrException.fieldMissing(field);
        }
        return value;
    }

    /** Nine digits whose last is the check digit of the other eight (mod 11), as every Portuguese tax ID. */
    private static String merchantTaxId(String value) {
        if (value.length() != TAX_ID_LENGTH || !digitsOnly(value)) {
            throw ReceiptQrException.fieldMalformed(MERCHANT_TAX_ID);
        }
        if (value.charAt(TAX_ID_LENGTH - 1) - '0' != checkDigit(value)) {
            throw ReceiptQrException.merchantTaxIdInvalid();
        }
        return value;
    }

    /** Weights 9 down to 2 on the first eight digits; a remainder of 0 or 1 gives 0. */
    private static int checkDigit(String taxId) {
        int sum = 0;
        for (int i = 0; i < TAX_ID_LENGTH - 1; i++) {
            sum += (taxId.charAt(i) - '0') * (TAX_ID_LENGTH - i);
        }
        int remainder = sum % 11;
        return remainder < 2 ? 0 : 11 - remainder;
    }

    /** {@code YYYYMMDD}, a day that exists. */
    private static LocalDate date(String value) {
        if (value.length() != 8 || !digitsOnly(value)) {
            throw ReceiptQrException.fieldMalformed(DATE);
        }
        try {
            return LocalDate.of(
                    Integer.parseInt(value.substring(0, 4)),
                    Integer.parseInt(value.substring(4, 6)),
                    Integer.parseInt(value.substring(6, 8)));
        } catch (DateTimeException notADay) {
            throw ReceiptQrException.fieldMalformed(DATE);
        }
    }

    /**
     * Text kept as it is, which a database column must be able to hold: Postgres refuses the NUL
     * character in {@code text}, so control characters are refused here rather than there.
     */
    private static String text(Map<ReceiptField, String> fields, ReceiptField field, int maxLength) {
        String value = required(fields, field);
        if (value.isEmpty() || value.length() > maxLength || value.chars().anyMatch(Character::isISOControl)) {
            throw ReceiptQrException.fieldMalformed(field);
        }
        return value;
    }

    /**
     * An amount such as {@code 12.50}, {@code 12.5} or {@code 12} in cents, read digit by digit: no
     * {@code double}, {@code float} or {@code BigDecimal}, which could round or accept {@code 1e3}.
     * A sign, a comma, more than two decimals or a second point make it malformed.
     */
    private static long minorUnits(Map<ReceiptField, String> fields, ReceiptField field) {
        String value = required(fields, field);
        int point = value.indexOf('.');
        String units = point < 0 ? value : value.substring(0, point);
        String cents = point < 0 ? "" : value.substring(point + 1);
        boolean wellFormed = value.length() <= AMOUNT_MAX_LENGTH
                && !units.isEmpty()
                && digitsOnly(units)
                && (point < 0 || (!cents.isEmpty() && cents.length() <= 2 && digitsOnly(cents)));
        if (!wellFormed) {
            throw ReceiptQrException.fieldMalformed(field);
        }
        long minor = 0;
        for (int i = 0; i < units.length(); i++) {
            minor = minor * 10 + (units.charAt(i) - '0');
        }
        for (int i = 0; i < 2; i++) {
            minor = minor * 10 + (i < cents.length() ? cents.charAt(i) - '0' : 0);
        }
        return minor;
    }

    /** ASCII digits only: {@link Character#isDigit} would also take the digits of other scripts. */
    private static boolean digitsOnly(String value) {
        return value.chars().allMatch(c -> c >= '0' && c <= '9');
    }
}
