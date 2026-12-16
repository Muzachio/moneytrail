package io.github.muzachio.moneytrail.invoices.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.muzachio.moneytrail.shared.Money;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.jspecify.annotations.Nullable;

/**
 * jqwik generates receipts from invented parts: tax IDs of eight random digits and their check
 * digit, days from 2000 to 2099, document ids and ATCUDs, amounts up to the specification's sixteen
 * characters in each way they may be written, and the fields the parser ignores (the buyer's tax ID
 * and country among them), in any order. Never a real receipt's code: it carries a real tax ID.
 */
class ReceiptQrParserProperties {

    /** Thirteen digits, a point and two decimals: the specification's sixteen characters. */
    private static final long MAX_AMOUNT = 9_999_999_999_999_99L;

    private static final String AMOUNT = "[0-9]+(\\.[0-9]{1,2})?";

    @Property
    void aValidReceiptReadsBackAsTheSameFieldsWhateverTheOrder(
            @ForAll("receipts") Sample sample, @ForAll Random random) {
        assertThat(ReceiptQrParser.parse(sample.text(random))).isEqualTo(sample.receipt());
    }

    @Property
    void anyOtherTextIsRefusedWithTheParsersOwnError(@ForAll String text) {
        assertThatThrownBy(() -> ReceiptQrParser.parse(text)).isInstanceOf(ReceiptQrException.class);
    }

    /**
     * Texts that look like a QR code, with the letters the parser reads and values made of the
     * characters an amount, a date or a tax ID is made of, so they get past the first checks.
     */
    @Property
    void textMadeOfFieldsIsReadOrRefusedWithTheParsersOwnErrorAndNothingElse(@ForAll("fieldLikeTexts") String text) {
        try {
            ReceiptQrParser.parse(text);
        } catch (ReceiptQrException refused) {
            assertThat(refused.code()).startsWith("receipt_qr_");
        }
    }

    @Property
    void aReceiptWithOneFieldMissingOrBrokenIsRefusedNamingThatField(
            @ForAll("receipts") Sample sample, @ForAll("brokenFields") Broken broken, @ForAll Random random) {
        String text = sample.with(broken.field(), broken.value()).text(random);

        assertThatThrownBy(() -> ReceiptQrParser.parse(text))
                .isInstanceOfSatisfying(ReceiptQrException.class, refused -> {
                    assertThat(refused.getMessage())
                            .startsWith("Field " + broken.field().letter() + " ");
                    if (broken.value() == null) {
                        assertThat(refused.code()).isEqualTo("receipt_qr_field_missing");
                    }
                });
    }

    @Provide
    Arbitrary<Sample> receipts() {
        Arbitrary<Long> totals = Arbitraries.longs().between(1, MAX_AMOUNT);
        Arbitrary<Long> taxes = Arbitraries.longs().between(0, MAX_AMOUNT);
        return Combinators.combine(
                        taxIds(),
                        Arbitraries.of(DocumentType.class),
                        days(),
                        documentIds(),
                        atcuds(),
                        Combinators.combine(taxes, amountStyles()).as(Amount::new),
                        Combinators.combine(totals, amountStyles()).as(Amount::new),
                        ignoredFields())
                .as(Sample::of);
    }

    @Provide
    Arbitrary<String> fieldLikeTexts() {
        Arbitrary<String> part = Combinators.combine(
                        Arbitraries.of("A", "B", "C", "D", "E", "F", "G", "H", "N", "O", "Q", ""),
                        Arbitraries.strings().withChars("0123456789.:-NFTSRC ").ofMaxLength(12))
                .as((letter, value) -> letter + ":" + value);
        return part.list().ofMaxSize(12).map(parts -> String.join("*", parts));
    }

    @Provide
    Arbitrary<Broken> brokenFields() {
        Arbitrary<Broken> missing = Arbitraries.of(ReceiptField.class).map(field -> new Broken(field, null));
        return Arbitraries.oneOf(
                missing,
                broken(ReceiptField.MERCHANT_TAX_ID, invalidTaxIds()),
                broken(
                        ReceiptField.DOCUMENT_TYPE,
                        Arbitraries.oneOf(noise(), Arbitraries.of("ND", "RC", "RG", "GT", "GR", "OR", "PF", "ft", "F"))
                                .filter(value -> DocumentType.ofCode(value).isEmpty())),
                broken(
                        ReceiptField.DOCUMENT_STATUS,
                        Arbitraries.oneOf(noise(), Arbitraries.of("A", "F", "S", "R", "n"))
                                .filter(value -> !value.equals("N"))),
                broken(
                        ReceiptField.DATE,
                        Arbitraries.oneOf(
                                        noise(), Arbitraries.strings().numeric().ofLength(8))
                                .filter(value -> !isDay(value))),
                broken(ReceiptField.DOCUMENT_ID, tooLongOrEmptyOrControl(ReceiptQrParser.DOCUMENT_ID_MAX_LENGTH)),
                broken(ReceiptField.ATCUD, tooLongOrEmptyOrControl(ReceiptQrParser.ATCUD_MAX_LENGTH)),
                broken(ReceiptField.TOTAL_TAX, invalidAmounts()),
                broken(
                        ReceiptField.TOTAL,
                        Arbitraries.oneOf(invalidAmounts(), Arbitraries.of("0", "0.0", "0.00", "000.00"))));
    }

    private static Arbitrary<Broken> broken(ReceiptField field, Arbitrary<String> values) {
        return values.map(value -> new Broken(field, value));
    }

    private static Arbitrary<String> taxIds() {
        return Arbitraries.strings().numeric().ofLength(8).map(digits -> digits + checkDigit(digits));
    }

    /**
     * The usual check: weights 9 down to 2, a remainder of 0 or 1 gives 0. Written again here, apart
     * from the parser's, so a mistake in one of them fails the properties.
     */
    private static int checkDigit(String eightDigits) {
        int sum = 0;
        for (int i = 0; i < 8; i++) {
            sum += Character.digit(eightDigits.charAt(i), 10) * (9 - i);
        }
        int check = 11 - sum % 11;
        return check >= 10 ? 0 : check;
    }

    private static Arbitrary<String> invalidTaxIds() {
        Arbitrary<String> wrongCheckDigit = Combinators.combine(
                        Arbitraries.strings().numeric().ofLength(8),
                        Arbitraries.integers().between(1, 9))
                .as((digits, shift) -> digits + (checkDigit(digits) + shift) % 10);
        Arbitrary<String> notNineDigits = Arbitraries.oneOf(
                        noise(), Arbitraries.strings().numeric().ofMinLength(0).ofMaxLength(12))
                .filter(value -> !value.matches("[0-9]{9}"));
        return Arbitraries.oneOf(wrongCheckDigit, notNineDigits);
    }

    private static Arbitrary<LocalDate> days() {
        return Arbitraries.longs()
                .between(
                        LocalDate.of(2000, 1, 1).toEpochDay(),
                        LocalDate.of(2099, 12, 31).toEpochDay())
                .map(LocalDate::ofEpochDay);
    }

    private static boolean isDay(String value) {
        if (!value.matches("[0-9]{8}")) {
            return false;
        }
        try {
            LocalDate.parse(value, DateTimeFormatter.BASIC_ISO_DATE);
            return true;
        } catch (DateTimeException notADay) {
            return false;
        }
    }

    /** Like {@code FT A/123} or {@code FS 2026B/4567}, or any printable text without spaces. */
    private static Arbitrary<String> documentIds() {
        Arbitrary<String> usual = Combinators.combine(
                        Arbitraries.of("FT", "FS", "FR", "NC"),
                        Arbitraries.strings().alpha().numeric().ofMinLength(1).ofMaxLength(10),
                        Arbitraries.integers().between(1, 999_999))
                .as((type, series, number) -> type + " " + series + "/" + number);
        return Arbitraries.oneOf(usual, printable(1, ReceiptQrParser.DOCUMENT_ID_MAX_LENGTH));
    }

    /** Like {@code JJ37MKLN-1234}, {@code 0} for a document without one, or any printable text. */
    private static Arbitrary<String> atcuds() {
        Arbitrary<String> usual = Combinators.combine(
                        Arbitraries.strings().withCharRange('A', 'Z').numeric().ofLength(8),
                        Arbitraries.integers().between(1, 99_999_999))
                .as((code, number) -> code + "-" + number);
        return Arbitraries.oneOf(usual, Arbitraries.just("0"), printable(1, ReceiptQrParser.ATCUD_MAX_LENGTH));
    }

    /**
     * Printable ASCII without spaces or {@code *}: a value never holds the separator, and the parser
     * strips the text's ends, where a value may sit.
     */
    private static Arbitrary<String> printable(int minLength, int maxLength) {
        return Arbitraries.strings()
                .withCharRange('!', '~')
                .excludeChars('*')
                .ofMinLength(minLength)
                .ofMaxLength(maxLength);
    }

    private static Arbitrary<String> tooLongOrEmptyOrControl(int maxLength) {
        Arbitrary<String> withControl = Combinators.combine(
                        printable(0, 10),
                        Arbitraries.chars().with('\u0000', '\u0007', '\t', '\n', '\u007f'),
                        printable(1, 10))
                .as((before, control, after) -> before + control + after);
        return Arbitraries.oneOf(Arbitraries.just(""), printable(maxLength + 1, maxLength + 40), withControl);
    }

    private static Arbitrary<Integer> amountStyles() {
        return Arbitraries.integers().between(0, 2);
    }

    private static Arbitrary<String> invalidAmounts() {
        return Arbitraries.oneOf(
                        noise(),
                        Arbitraries.strings().withChars("0123456789.,-+e").ofMaxLength(20),
                        Arbitraries.of("12.505", "-1.00", "+1.00", "1,50", "1e3", ".50", "12.", "1.2.3", "0x10"),
                        Arbitraries.strings().numeric().ofLength(17))
                .filter(value -> !(value.matches(AMOUNT) && value.length() <= ReceiptQrParser.AMOUNT_MAX_LENGTH));
    }

    /** Any text without the separator that the parser's stripping of the text's ends leaves as it is. */
    private static Arbitrary<String> noise() {
        return Arbitraries.strings()
                .ofMaxLength(20)
                .excludeChars('*')
                .filter(value -> value.strip().equals(value));
    }

    /**
     * Fields the parser ignores, each there or not: the buyer's tax ID and country, the tax region,
     * a tax base and its tax, the hash characters, the certificate and free text.
     */
    private static Arbitrary<List<String>> ignoredFields() {
        return Combinators.combine(
                        Arbitraries.strings().numeric().ofLength(9).map(value -> "B:" + value),
                        Arbitraries.of("PT", "ES", "Desconhecido").map(value -> "C:" + value),
                        Arbitraries.of("PT", "PT-AC", "PT-MA", "0").map(value -> "I1:" + value),
                        Arbitraries.longs().between(0, 99_999).map(cents -> "I7:" + new Amount(cents, 2).text()),
                        Arbitraries.strings().alpha().numeric().ofLength(4).map(value -> "Q:" + value),
                        Arbitraries.strings().numeric().ofLength(4).map(value -> "R:" + value),
                        Arbitraries.strings()
                                .withCharRange(' ', '~')
                                .excludeChars('*')
                                .ofMaxLength(65)
                                .map(value -> "S:" + value),
                        Arbitraries.of(true, false).list().ofSize(7))
                .as((buyer, country, region, base, hash, certificate, freeText, kept) -> {
                    List<String> fields = List.of(buyer, country, region, base, hash, certificate, freeText);
                    List<String> ignored = new ArrayList<>();
                    for (int i = 0; i < fields.size(); i++) {
                        if (kept.get(i)) {
                            ignored.add(fields.get(i));
                        }
                    }
                    return ignored;
                });
    }

    /**
     * An amount in cents and how it is written: always with two decimals (0), with one when the last
     * is a zero (1), without decimals when both are (2).
     */
    record Amount(long cents, int style) {

        String text() {
            long units = cents / 100;
            long rest = cents % 100;
            if (style == 2 && rest == 0) {
                return Long.toString(units);
            }
            if (style >= 1 && rest % 10 == 0) {
                return units + "." + rest / 10;
            }
            return units + "." + (rest < 10 ? "0" : "") + rest;
        }
    }

    record Sample(Receipt receipt, Map<ReceiptField, String> fields, List<String> ignored) {

        static Sample of(
                String taxId,
                DocumentType type,
                LocalDate date,
                String documentId,
                String atcud,
                Amount tax,
                Amount total,
                List<String> ignored) {
            Map<ReceiptField, String> fields = new EnumMap<>(ReceiptField.class);
            fields.put(ReceiptField.MERCHANT_TAX_ID, taxId);
            fields.put(ReceiptField.DOCUMENT_TYPE, type.code());
            fields.put(ReceiptField.DOCUMENT_STATUS, "N");
            fields.put(ReceiptField.DATE, date.format(DateTimeFormatter.BASIC_ISO_DATE));
            fields.put(ReceiptField.DOCUMENT_ID, documentId);
            fields.put(ReceiptField.ATCUD, atcud);
            fields.put(ReceiptField.TOTAL_TAX, tax.text());
            fields.put(ReceiptField.TOTAL, total.text());
            Receipt receipt = new Receipt(
                    taxId,
                    type,
                    date,
                    documentId,
                    atcud,
                    new Money(tax.cents(), ReceiptQrParser.EUR),
                    new Money(total.cents(), ReceiptQrParser.EUR));
            return new Sample(receipt, fields, ignored);
        }

        /** The same sample with one field given another value, or none. */
        Sample with(ReceiptField field, @Nullable String value) {
            Map<ReceiptField, String> changed = new EnumMap<>(fields);
            if (value == null) {
                changed.remove(field);
            } else {
                changed.put(field, value);
            }
            return new Sample(receipt, changed, ignored);
        }

        String text(Random random) {
            List<String> parts = new ArrayList<>(ignored);
            fields.forEach((field, value) -> parts.add(field.letter() + ":" + value));
            Collections.shuffle(parts, random);
            return String.join("*", parts);
        }
    }

    record Broken(ReceiptField field, @Nullable String value) {}
}
