package io.github.muzachio.moneytrail.invoices.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.muzachio.moneytrail.shared.Money;
import java.lang.reflect.RecordComponent;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

/**
 * Invented samples only: the merchant is the specification's own example tax ID and the buyer the
 * AT's generic final consumer ({@code 999999990}). A real receipt's code carries a real person's
 * tax ID and never goes in the repository (CLAUDE.md).
 */
class ReceiptQrParserTests {

    private static final String MERCHANT = "500000000";
    private static final String BUYER = "999999990";
    private static final String BUYER_COUNTRY = "Desconhecido";

    /** In the specification's order, with the fields a simplified invoice of a shop usually has. */
    private static final String SAMPLE = "A:" + MERCHANT + "*B:" + BUYER + "*C:" + BUYER_COUNTRY
            + "*D:FS*E:N*F:20261216*G:FS 2026A/1234*H:JJ37MKLN-1234*I1:PT*I7:10.16*I8:2.34*N:2.34*O:12.50"
            + "*Q:ab1C*R:9999";

    @Test
    void readsTheFieldsTheAppKeeps() {
        Receipt receipt = ReceiptQrParser.parse(SAMPLE);

        assertThat(receipt)
                .isEqualTo(new Receipt(
                        MERCHANT,
                        DocumentType.SIMPLIFIED_INVOICE,
                        LocalDate.of(2026, 12, 16),
                        "FS 2026A/1234",
                        "JJ37MKLN-1234",
                        eur(234),
                        eur(1250)));
        assertThat(receipt.type()).isEqualTo(Receipt.Type.EXPENSE);
    }

    @ParameterizedTest
    @CsvSource({
        "FT, INVOICE, EXPENSE",
        "FS, SIMPLIFIED_INVOICE, EXPENSE",
        "FR, INVOICE_RECEIPT, EXPENSE",
        "NC, CREDIT_NOTE, INCOME"
    })
    void invoicesAreExpensesAndCreditNotesIncomes(String code, DocumentType documentType, Receipt.Type type) {
        Receipt receipt = ReceiptQrParser.parse(with("D", code));

        assertThat(receipt.documentType()).isEqualTo(documentType);
        assertThat(receipt.type()).isEqualTo(type);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ND", "RC", "RG", "GT", "GR", "OR", "PF", "CM", "ft", "F", "FTX", ""})
    void refusesAnyOtherDocumentType(String code) {
        assertRefused(with("D", code), "receipt_qr_document_type_not_supported", "D");
    }

    @ParameterizedTest
    @ValueSource(strings = {"A", "F", "S", "R", "n", "NN", ""})
    void refusesADocumentThatIsNotNormal(String status) {
        assertRefused(with("E", status), "receipt_qr_document_not_normal", "E");
    }

    @ParameterizedTest
    @ValueSource(strings = {"123456789", "999999990", "500000000", "509999999"})
    void acceptsTaxIdsWithTheirCheckDigit(String taxId) {
        assertThat(ReceiptQrParser.parse(with("A", taxId)).merchantTaxId()).isEqualTo(taxId);
    }

    @ParameterizedTest
    @ValueSource(strings = {"123456780", "999999991", "500000001", "509999990"})
    void refusesATaxIdWithAWrongCheckDigit(String taxId) {
        assertRefused(with("A", taxId), "receipt_qr_merchant_tax_id_invalid", "A");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "50000000",
                "5000000000",
                "PT500000000",
                "50000000O",
                "-50000000",
                "\u0665\u0660\u0660\u0660\u0660\u0660\u0660\u0660\u0660"
            })
    void refusesATaxIdThatIsNotNineDigits(String taxId) {
        assertRefused(with("A", taxId), "receipt_qr_field_malformed", "A");
    }

    @ParameterizedTest
    @CsvSource({
        "12.50, 1250",
        "12.5, 1250",
        "12, 1200",
        "0.01, 1",
        "0012.30, 1230",
        "9999999999999.99, 999999999999999",
        "9999999999999999, 999999999999999900"
    })
    void readsAnAmountIntoCents(String text, long cents) {
        assertThat(ReceiptQrParser.parse(with("O", text)).total()).isEqualTo(eur(cents));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "12.505",
                "12.500",
                "-1.00",
                "+1.00",
                "1,50",
                "1e3",
                ".50",
                "12.",
                "1.2.3",
                " 12.50",
                "12 .50",
                "0x10",
                "Infinity",
                "NaN",
                "",
                "99999999999999999",
                "\u0661\u0662.50"
            })
    void refusesAnAmountThatIsNotDigitsAndAtMostTwoDecimals(String text) {
        assertRefused(with("O", text), "receipt_qr_field_malformed", "O");
        assertRefused(with("N", text), "receipt_qr_field_malformed", "N");
    }

    @Test
    void refusesATotalOfZeroButNotATaxOfZero() {
        assertRefused(with("O", "0.00"), "receipt_qr_total_not_above_zero", "O");

        assertThat(ReceiptQrParser.parse(with("N", "0.00")).totalTax()).isEqualTo(eur(0));
    }

    @ParameterizedTest
    @CsvSource({"20240229, 2024-02-29", "20000101, 2000-01-01", "20261231, 2026-12-31"})
    void readsTheDate(String text, LocalDate date) {
        assertThat(ReceiptQrParser.parse(with("F", text)).date()).isEqualTo(date);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "20260229",
                "20261301",
                "20261232",
                "20261200",
                "2026121",
                "202612160",
                "2026-12-16",
                "16122026x",
                ""
            })
    void refusesADateThatIsNotADay(String text) {
        assertRefused(with("F", text), "receipt_qr_field_malformed", "F");
    }

    @Test
    void keepsTheDocumentIdAndTheAtcudAsTheyAre() {
        Receipt receipt = ReceiptQrParser.parse(with("G", "FT FT.2026:7/0001").replace("H:JJ37MKLN-1234", "H:0"));

        assertThat(receipt.documentId()).isEqualTo("FT FT.2026:7/0001");
        assertThat(receipt.atcud()).isEqualTo("0");
    }

    @Test
    void refusesADocumentIdOrAnAtcudThatIsEmptyTooLongOrHasControlCharacters() {
        assertThat(ReceiptQrParser.parse(with("G", "G".repeat(60))).documentId())
                .hasSize(60);
        assertThat(ReceiptQrParser.parse(with("H", "H".repeat(70))).atcud()).hasSize(70);

        assertRefused(with("G", "G".repeat(61)), "receipt_qr_field_malformed", "G");
        assertRefused(with("H", "H".repeat(71)), "receipt_qr_field_malformed", "H");
        for (String value : new String[] {"", "FT A\u0000/1", "FT A\n/1"}) {
            assertRefused(with("G", value), "receipt_qr_field_malformed", "G");
            assertRefused(with("H", value), "receipt_qr_field_malformed", "H");
        }
    }

    @ParameterizedTest
    @EnumSource(ReceiptField.class)
    void refusesAReceiptWithoutAFieldItReads(ReceiptField field) {
        assertRefused(without(field.letter()), "receipt_qr_field_missing", field.letter());
    }

    @ParameterizedTest
    @EnumSource(ReceiptField.class)
    void refusesAFieldItReadsGivenTwice(ReceiptField field) {
        String value = fields(SAMPLE).get(field.letter());

        assertRefused(SAMPLE + "*" + field.letter() + ":" + value, "receipt_qr_field_malformed", field.letter());
    }

    @Test
    void ignoresTheFieldsItDoesNotReadTheirOrderAndALineBreakOrSeparatorAtTheEnd() {
        Receipt expected = ReceiptQrParser.parse(SAMPLE);
        String reordered = "O:12.50*N:2.34*H:JJ37MKLN-1234*G:FS 2026A/1234*F:20261216*E:N*D:FS*A:" + MERCHANT;

        assertThat(ReceiptQrParser.parse(reordered)).isEqualTo(expected);
        assertThat(ReceiptQrParser.parse(SAMPLE + "*S:Mesa 4: obrigado*Z9:new field*B:" + BUYER))
                .isEqualTo(expected);
        assertThat(ReceiptQrParser.parse(SAMPLE + "*\r\n")).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "   ",
                "hello",
                "A500000000",
                ":500000000*D:FS",
                "https://example.com/receipt",
                "A:500000000*D:FS*E:N*F:20261216*G:1*H:0*N:0*O:1*nothing"
            })
    void refusesATextThatIsNotAReceiptsQrCode(String text) {
        assertRefused(text, "receipt_qr_unreadable", null);
    }

    @Test
    void theBuyersTaxIdAndCountryAreInNoFieldNorToString() {
        Receipt receipt = ReceiptQrParser.parse(SAMPLE);

        assertThat(Arrays.stream(Receipt.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("merchantTaxId", "documentType", "date", "documentId", "atcud", "totalTax", "total");
        assertThat(receipt.toString()).doesNotContain(BUYER).doesNotContain(BUYER_COUNTRY);
        // Without fields B and C, as the browser sends it (ADR-0019), the receipt is the same.
        assertThat(ReceiptQrParser.parse(without("B").replace("*C:" + BUYER_COUNTRY, "")))
                .isEqualTo(receipt);
    }

    @Test
    void theBuyersTaxIdAndCountryAreInNoErrorMessage() {
        String[] refused = {
            with("A", "500000001"),
            with("A", "5"),
            with("D", "RC"),
            with("E", "A"),
            with("F", "20261301"),
            with("G", ""),
            with("H", ""),
            with("N", "1.234"),
            with("O", "0"),
            without("O"),
            SAMPLE + "*broken",
            // A buyer's tax ID where the merchant's should be is named as field A, never quoted.
            with("A", BUYER + "0"),
        };
        for (String text : refused) {
            assertThatThrownBy(() -> ReceiptQrParser.parse(text))
                    .isInstanceOfSatisfying(ReceiptQrException.class, error -> {
                        assertThat(error.getMessage()).doesNotContain(BUYER).doesNotContain(BUYER_COUNTRY);
                        assertThat(error.toString()).doesNotContain(BUYER).doesNotContain(BUYER_COUNTRY);
                        assertThat(error.getCause()).isNull();
                    });
        }
    }

    @Test
    void refusalsAreUnprocessableContent() {
        assertThatThrownBy(() -> ReceiptQrParser.parse("hello"))
                .isInstanceOfSatisfying(
                        ReceiptQrException.class,
                        error -> assertThat(error.status()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
    }

    private static void assertRefused(String text, String code, @Nullable String letter) {
        assertThatThrownBy(() -> ReceiptQrParser.parse(text))
                .isInstanceOfSatisfying(ReceiptQrException.class, error -> {
                    assertThat(error.code()).isEqualTo(code);
                    if (letter != null) {
                        assertThat(error.getMessage()).startsWith("Field " + letter + " ");
                    }
                });
    }

    /** The sample with one field's value changed. */
    private static String with(String letter, String value) {
        Map<String, String> fields = fields(SAMPLE);
        fields.put(letter, value);
        return join(fields);
    }

    private static String without(String letter) {
        Map<String, String> fields = fields(SAMPLE);
        fields.remove(letter);
        return join(fields);
    }

    private static Map<String, String> fields(String text) {
        return Arrays.stream(text.split("\\*"))
                .map(part -> part.split(":", 2))
                .collect(Collectors.toMap(pair -> pair[0], pair -> pair[1], (a, b) -> b, LinkedHashMap::new));
    }

    private static String join(Map<String, String> fields) {
        return fields.entrySet().stream()
                .map(field -> field.getKey() + ":" + field.getValue())
                .collect(Collectors.joining("*"));
    }

    private static Money eur(long cents) {
        return new Money(cents, ReceiptQrParser.EUR);
    }
}
