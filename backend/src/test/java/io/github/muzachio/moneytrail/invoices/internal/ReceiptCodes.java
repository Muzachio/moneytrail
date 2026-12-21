package io.github.muzachio.moneytrail.invoices.internal;

/**
 * Invented receipts' QR codes for the API tests: tax IDs with a valid check digit, invented dates,
 * amounts and document ids. A real receipt's code carries a real person's tax ID and never goes in
 * the repository (CLAUDE.md).
 */
final class ReceiptCodes {

    /** The specification's own example of a merchant's tax ID. */
    static final String MERCHANT = "500000000";

    /** Another merchant, whose check digit {@link #taxId} works out. */
    static final String OTHER_MERCHANT = taxId("50100000");

    /** An invented person's tax ID, never a real one: the buyer, which nothing may keep. */
    static final String BUYER = taxId("28765432");

    private ReceiptCodes() {}

    /**
     * A receipt's code in the specification's order, with the buyer's tax ID and country, the tax
     * base of the normal rate and the hash characters, which the app ignores.
     *
     * @param type field D: {@code FT}, {@code FS}, {@code FR} or {@code NC}
     * @param documentId field G, which with the merchant identifies the receipt
     * @param day field F, {@code YYYYMMDD}
     * @param tax field N and {@code total} field O, as the code writes them, such as {@code 2.34}
     */
    static String code(String merchant, String type, String documentId, String day, String tax, String total) {
        return "A:" + merchant + "*B:" + BUYER + "*C:PT*D:" + type + "*E:N*F:" + day + "*G:" + documentId
                + "*H:JJ37MKLN-" + documentId.length() + "*I1:PT*I7:10.16*I8:" + tax + "*N:" + tax + "*O:" + total
                + "*Q:ab1C*R:9999";
    }

    /** An invoice of {@link #MERCHANT} for 12.50, 2.34 of it tax, on 16 December 2026. */
    static String invoice(String documentId) {
        return code(MERCHANT, "FT", documentId, "20261216", "2.34", "12.50");
    }

    /** A credit note of {@link #MERCHANT} giving 4.99 back, 0.93 of it tax, on 17 December 2026. */
    static String creditNote(String documentId) {
        return code(MERCHANT, "NC", documentId, "20261217", "0.93", "4.99");
    }

    /** The eight digits and their check digit: weights 9 down to 2, mod 11, as every Portuguese tax ID. */
    static String taxId(String firstEight) {
        int sum = 0;
        for (int i = 0; i < 8; i++) {
            sum += (firstEight.charAt(i) - '0') * (9 - i);
        }
        int remainder = sum % 11;
        return firstEight + (remainder < 2 ? 0 : 11 - remainder);
    }
}
