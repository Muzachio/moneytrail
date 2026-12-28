package io.github.muzachio.moneytrail.imports.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.muzachio.moneytrail.imports.internal.CsvRecords.CsvRecord;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/** What a file says about itself. Every statement here is invented. */
class StatementTests {

    private static final Charset WINDOWS_1252 = Charset.forName("windows-1252");
    private static final String BYTE_ORDER_MARK = String.valueOf((char) 0xFEFF);

    @Test
    void readsUtf8WithAndWithoutAByteOrderMark() {
        String file = "Data;Descrição;Valor\n05-11-2026;Café;-1,20\n";

        for (String text : List.of(file, BYTE_ORDER_MARK + file)) {
            Statement statement = read(text);
            assertThat(statement.encoding()).isEqualTo(Statement.Encoding.UTF_8);
            assertThat(statement.columns()).containsExactly("Data", "Descrição", "Valor");
            assertThat(statement.rows()).containsExactly(new CsvRecord(2, List.of("05-11-2026", "Café", "-1,20")));
        }
    }

    @Test
    void readsWindows1252() {
        Statement statement =
                Statement.read("Data;Descrição;Valor\n05-11-2026;Café 5 €;-1,20\n".getBytes(WINDOWS_1252));

        assertThat(statement.encoding()).isEqualTo(Statement.Encoding.WINDOWS_1252);
        assertThat(statement.columns()).containsExactly("Data", "Descrição", "Valor");
        assertThat(statement.rows().getFirst().cells()).containsExactly("05-11-2026", "Café 5 €", "-1,20");
    }

    /** The commas of the decimals split every row in as many columns too, but in fewer. */
    @Test
    void tellsTheSeparatorFromTheDecimalCommas() {
        Statement statement = read("""
                Date;Description;Amount;Balance
                05-11-2026;Bakery, corner;-1,20;98,80
                06-11-2026;Bakery, corner;-1,20;97,60
                """);

        assertThat(statement.separator()).isEqualTo(Separator.SEMICOLON);
        assertThat(statement.columns()).hasSize(4);
    }

    @Test
    void readsCommasWithQuotedCellsAndTabs() {
        Statement commas = read("Date,Description,Amount\r\n2026-11-05,\"Bakery, \"\"the\"\" corner\",\"-1,20\"\r\n");
        assertThat(commas.separator()).isEqualTo(Separator.COMMA);
        assertThat(commas.rows().getFirst().cells()).containsExactly("2026-11-05", "Bakery, \"the\" corner", "-1,20");

        Statement tabs = read("Date\tDescription\tAmount\r2026-11-05\tBakery\t-1.20\r");
        assertThat(tabs.separator()).isEqualTo(Separator.TAB);
        assertThat(tabs.rows().getFirst().cells()).containsExactly("2026-11-05", "Bakery", "-1.20");
    }

    /** A bank that quotes nothing may still write one: the rows after it must not disappear in its cell. */
    @Test
    void takesAQuoteThatNothingClosesAsText() {
        Statement statement = read("Date;Description;Amount\n05-11-2026;\"Bakery;-1,20\n06-11-2026;Tea;-2,00\n");

        assertThat(statement.separator()).isEqualTo(Separator.SEMICOLON);
        assertThat(statement.rows())
                .containsExactly(
                        new CsvRecord(2, List.of("05-11-2026", "\"Bakery", "-1,20")),
                        new CsvRecord(3, List.of("06-11-2026", "Tea", "-2,00")));
    }

    /** The line is what the person finds the row by in their file, so blank lines and quoted breaks count. */
    @Test
    void numbersARowByTheLineItStartsOn() {
        Statement statement =
                read("Date;Description;Amount\n\n05-11-2026;\"Two\r\nlines\";-1,20\n;;\n06-11-2026;Tea;-2,00");

        assertThat(statement.rows())
                .containsExactly(
                        new CsvRecord(3, List.of("05-11-2026", "Two\r\nlines", "-1,20")),
                        new CsvRecord(6, List.of("06-11-2026", "Tea", "-2,00")));
    }

    @Test
    void leavesOutTheLinesABankWritesAboveTheColumnNames() {
        Statement statement = read("""
                Account movements
                Account ;0000 - EUR - Current account
                From ;01-11-2026
                To ;30-11-2026

                Date ;Value date ;Description ;Debit ;Credit ;Balance ;
                05-11-2026;05-11-2026;Bakery;1,20;;98,80;
                06-11-2026;06-11-2026;Salary;;1.000,00;1.098,80;
                 ; ; ; ;Balance ;1.098,80 ;
                """);

        assertThat(statement.columns())
                .containsExactly("Date ", "Value date ", "Description ", "Debit ", "Credit ", "Balance ", "");
        assertThat(statement.rows()).extracting(CsvRecord::line).containsExactly(7, 8, 9);
    }

    /** A spreadsheet saved as CSV pads every line to the same number of cells. */
    @Test
    void findsTheColumnNamesUnderPaddedLines() {
        Statement statement = read("""
                Account;0000 EUR;;
                Opening balance;100,00;;
                Date;Description;Amount;Balance
                05-11-2026;Bakery;-1,20;98,80
                """);

        assertThat(statement.columns()).containsExactly("Date", "Description", "Amount", "Balance");
        assertThat(statement.rows()).hasSize(1);
    }

    @Test
    void keepsAFirstRowWithADateThatDoesNotExist() {
        Statement statement = read("Date;Description;Amount\n31-02-2026;Bakery;-1,20\n01-03-2026;Bakery;-1,20\n");

        assertThat(statement.columns()).containsExactly("Date", "Description", "Amount");
        assertThat(statement.rows()).hasSize(2);
    }

    /** Taking the first transaction as the column names would lose it without a word. */
    @Test
    void refusesAFileThatStartsWithATransaction() {
        assertRefused("05-11-2026;Bakery;-1,20\n06-11-2026;Bakery;-1,20\n", "import_header_missing");
    }

    @Test
    void refusesWhatIsNotATableOfRows() {
        assertRefused("", "import_file_unreadable");
        assertRefused("just a line of text\nand another\n", "import_file_unreadable");
        assertRefused("Date;Description;Amount\n", "import_file_empty");
        assertRefused("Date;Description;Amount\n;;\n\n", "import_file_empty");
        assertRefused("a;".repeat(100) + "b\n" + "1;".repeat(100) + "2\n", "import_file_unreadable");
        // A spreadsheet file, and text in UTF-16.
        assertRefused("PK" + (char) 3 + (char) 4 + (char) 0 + "a;b\nc;d\n", "import_file_unreadable");
        assertThatThrownBy(() -> Statement.read("Date;Amount\n1;2\n".getBytes(StandardCharsets.UTF_16LE)))
                .extracting("code")
                .isEqualTo("import_file_unreadable");
    }

    @Test
    void readsUpTo5000Rows() {
        String header = "Date;Description;Amount\n";
        String row = "05-11-2026;Bakery;-1,20\n";

        assertThat(read(header + row.repeat(5_000)).rows()).hasSize(5_000);
        assertRefused(header + row.repeat(5_001), "import_too_many_rows");
        assertRefused(header + row.repeat(40_000), "import_too_many_rows");
    }

    /** Some banks end only the rows, or only the column names, with a separator. */
    @Test
    void fitsRowsThatDifferByEmptyCellsAtTheEndOnly() {
        Statement longer = read("Date;Description;Amount\n05-11-2026;Bakery;-1,20;\n");
        assertThat(longer.cellsOf(longer.rows().getFirst())).contains(List.of("05-11-2026", "Bakery", "-1,20"));

        Statement shorter = read("Date;Description;Amount;\n05-11-2026;Bakery;-1,20\n");
        assertThat(shorter.cellsOf(shorter.rows().getFirst())).contains(List.of("05-11-2026", "Bakery", "-1,20", ""));

        // An unquoted separator in the description moved the amount to another column.
        Statement shifted = read("Date;Description;Amount\n05-11-2026;Bakery; corner;-1,20\n06-11-2026;Tea;-2,00\n");
        assertThat(shifted.cellsOf(shifted.rows().getFirst())).isEmpty();
        assertThat(shifted.column(1)).containsExactly("Tea");
    }

    private static void assertRefused(String file, String code) {
        assertThatThrownBy(() -> read(file))
                .as(code)
                .isInstanceOf(ImportException.class)
                .extracting("code")
                .isEqualTo(code);
    }

    private static Statement read(String text) {
        return Statement.read(text.getBytes(StandardCharsets.UTF_8));
    }
}
