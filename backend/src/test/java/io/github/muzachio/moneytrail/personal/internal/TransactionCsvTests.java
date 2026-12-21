package io.github.muzachio.moneytrail.personal.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.muzachio.moneytrail.ledger.Account;
import io.github.muzachio.moneytrail.ledger.AccountKind;
import io.github.muzachio.moneytrail.shared.Money;
import java.io.IOException;
import java.io.StringWriter;
import java.time.LocalDate;
import java.util.Currency;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The lines of the CSV export in each language (api/openapi.yaml, exportTransactions). */
class TransactionCsvTests {

    private static final Currency EUR = Currency.getInstance("EUR");
    private static final String BYTE_ORDER_MARK = String.valueOf((char) 0xFEFF);
    private static final Account CHECKING = new Account(
            UUID.randomUUID(), UUID.randomUUID(), AccountKind.ASSET, "checking", "Everyday checking", EUR, null);

    @Test
    void startsWithTheByteOrderMarkAndTheEnglishColumns() throws IOException {
        assertThat(headerIn(CsvLanguage.ENGLISH))
                .isEqualTo(BYTE_ORDER_MARK + "Date,Type,Description,Category,Account,Amount,Currency\r\n");
    }

    @Test
    void startsWithTheByteOrderMarkAndThePortugueseColumns() throws IOException {
        assertThat(headerIn(CsvLanguage.PORTUGUESE))
                .isEqualTo(BYTE_ORDER_MARK + "Data;Tipo;Descrição;Categoria;Conta;Valor;Moeda\r\n");
    }

    @Test
    void writesARowWithCommasAndADecimalPointInEnglish() throws IOException {
        ExportRow row = new ExportRow(
                LocalDate.of(2026, 11, 29),
                UserTransaction.Type.EXPENSE,
                "Mercearia Ribeiro",
                UUID.randomUUID(),
                CHECKING,
                new Money(-3872, EUR));

        assertThat(rowIn(CsvLanguage.ENGLISH, row, "Food"))
                .isEqualTo("2026-11-29,Expense,Mercearia Ribeiro,Food,Everyday checking,-38.72,EUR\r\n");
    }

    @Test
    void writesARowWithSemicolonsAndADecimalCommaInPortuguese() throws IOException {
        ExportRow row = new ExportRow(
                LocalDate.of(2026, 11, 25),
                UserTransaction.Type.INCOME,
                "Salary",
                UUID.randomUUID(),
                CHECKING,
                new Money(187499, EUR));

        assertThat(rowIn(CsvLanguage.PORTUGUESE, row, "Salário"))
                .isEqualTo("2026-11-25;Receita;Salary;Salário;Everyday checking;1874,99;EUR\r\n");
    }

    @Test
    void namesEachTypeInEachLanguage() {
        assertThat(CsvLanguage.ENGLISH.type(UserTransaction.Type.TRANSFER)).isEqualTo("Transfer");
        assertThat(CsvLanguage.PORTUGUESE.type(UserTransaction.Type.EXPENSE)).isEqualTo("Despesa");
        assertThat(CsvLanguage.PORTUGUESE.type(UserTransaction.Type.TRANSFER)).isEqualTo("Transferência");
        assertThat(CsvLanguage.PORTUGUESE.name(KnownName.GIFTS_GIVEN)).isEqualTo("Presentes");
        assertThat(CsvLanguage.ENGLISH.name(KnownName.PHONE_INTERNET)).isEqualTo("Phone and internet");
    }

    @ParameterizedTest(name = "{0} is {1} in English and {2} in Portuguese")
    @CsvSource({
        "0, 0.00, '0,00'",
        "5, 0.05, '0,05'",
        "-5, -0.05, '-0,05'",
        "-100, -1.00, '-1,00'",
        "187499, 1874.99, '1874,99'",
        "123456789, 1234567.89, '1234567,89'"
    })
    void writesEveryDecimalAndNoThousandsSeparator(long minor, String english, String portuguese) {
        Money amount = new Money(minor, EUR);

        assertThat(CsvLanguage.ENGLISH.amount(amount)).isEqualTo(english);
        assertThat(CsvLanguage.PORTUGUESE.amount(amount)).isEqualTo(portuguese);
    }

    @Test
    void writesTheDecimalsOfEachCurrency() {
        assertThat(CsvLanguage.ENGLISH.amount(new Money(-1234, Currency.getInstance("JPY"))))
                .isEqualTo("-1234");
        assertThat(CsvLanguage.PORTUGUESE.amount(new Money(1234, Currency.getInstance("BHD"))))
                .isEqualTo("1,234");
    }

    /** A spreadsheet would run each of these as a formula, or hide one behind a tab or a return. */
    @Test
    void putsAQuoteBeforeTextThatStartsAFormula() {
        TransactionCsv csv = new TransactionCsv(new StringWriter(), CsvLanguage.ENGLISH);

        assertThat(csv.text("=1+2")).isEqualTo("'=1+2");
        assertThat(csv.text("+351 912 345 678")).isEqualTo("'+351 912 345 678");
        assertThat(csv.text("-5 off")).isEqualTo("'-5 off");
        assertThat(csv.text("@SUM(A1:A9)")).isEqualTo("'@SUM(A1:A9)");
        assertThat(csv.text("\t=1+2")).isEqualTo("'\t=1+2");
        assertThat(csv.text("\r=1+2")).as("a return also needs quotes").isEqualTo("\"'\r=1+2\"");
        assertThat(csv.text("=HYPERLINK(\"https://example.com\")"))
                .as("and its quotes are doubled")
                .isEqualTo("\"'=HYPERLINK(\"\"https://example.com\"\")\"");
    }

    @Test
    void leavesTextAloneWhenOnlyItsMiddleLooksLikeAFormula() {
        TransactionCsv csv = new TransactionCsv(new StringWriter(), CsvLanguage.ENGLISH);

        assertThat(csv.text("Lunch = 9.80")).isEqualTo("Lunch = 9.80");
        assertThat(csv.text("Café @ Rua Augusta")).isEqualTo("Café @ Rua Augusta");
        assertThat(csv.text("Ana's gift")).isEqualTo("Ana's gift");
        assertThat(csv.text("")).isEmpty();
    }

    @Test
    void quotesTextWithTheSeparatorAQuoteOrALineBreak() {
        TransactionCsv english = new TransactionCsv(new StringWriter(), CsvLanguage.ENGLISH);
        TransactionCsv portuguese = new TransactionCsv(new StringWriter(), CsvLanguage.PORTUGUESE);

        assertThat(english.text("Lunch, with Ana")).isEqualTo("\"Lunch, with Ana\"");
        assertThat(portuguese.text("Lunch, with Ana"))
                .as("a comma is no separator")
                .isEqualTo("Lunch, with Ana");
        assertThat(portuguese.text("Lunch; with Ana")).isEqualTo("\"Lunch; with Ana\"");
        assertThat(english.text("Lunch; with Ana")).isEqualTo("Lunch; with Ana");
        assertThat(english.text("The \"good\" one")).isEqualTo("\"The \"\"good\"\" one\"");
        assertThat(english.text("Two\nlines")).isEqualTo("\"Two\nlines\"");
    }

    @Test
    void escapesTheAccountAndTheCategoryToo() throws IOException {
        Account typed =
                new Account(UUID.randomUUID(), UUID.randomUUID(), AccountKind.ASSET, "cash", "=Wallet", EUR, null);
        ExportRow row = new ExportRow(
                LocalDate.of(2026, 11, 29),
                UserTransaction.Type.EXPENSE,
                "-Coffee",
                UUID.randomUUID(),
                typed,
                new Money(-120, EUR));

        assertThat(rowIn(CsvLanguage.ENGLISH, row, "@Snacks"))
                .isEqualTo("2026-11-29,Expense,'-Coffee,'@Snacks,'=Wallet,-1.20,EUR\r\n");
    }

    private static String headerIn(CsvLanguage language) throws IOException {
        StringWriter out = new StringWriter();
        new TransactionCsv(out, language).header();
        return out.toString();
    }

    private static String rowIn(CsvLanguage language, ExportRow row, String category) throws IOException {
        StringWriter out = new StringWriter();
        new TransactionCsv(out, language).row(row, category);
        return out.toString();
    }
}
