package io.github.muzachio.moneytrail.personal.internal;

import java.io.IOException;
import java.io.Writer;
import java.util.List;

/**
 * Writes the CSV export's lines (RFC 4180) in a language's format. The cells the person typed are
 * escaped twice: for the CSV, and for the spreadsheet that opens it.
 */
final class TransactionCsv {

    // Without it Excel reads the file in the system's code page and shows "AlimentaÃ§Ã£o".
    private static final char BYTE_ORDER_MARK = (char) 0xFEFF;
    private static final String LINE_END = "\r\n";

    private final Writer out;
    private final CsvLanguage language;

    TransactionCsv(Writer out, CsvLanguage language) {
        this.out = out;
        this.language = language;
    }

    /** The byte order mark and the column names. */
    void header() throws IOException {
        out.write(BYTE_ORDER_MARK);
        out.write(language.header());
        out.write(LINE_END);
    }

    /** @param category the category's name as the app shows it in the language, empty for a transfer */
    void row(ExportRow row, String category) throws IOException {
        line(List.of(
                row.occurredOn().toString(),
                language.type(row.type()),
                text(row.description()),
                text(category),
                text(row.account().name()),
                language.amount(row.amount()),
                row.amount().currency().getCurrencyCode()));
    }

    private void line(List<String> cells) throws IOException {
        out.write(String.join(String.valueOf(language.separator()), cells));
        out.write(LINE_END);
    }

    /**
     * Text from the person, made safe to open: a spreadsheet runs a cell that starts with {@code =},
     * {@code +}, {@code -} or {@code @} as a formula, and a tab or a carriage return before one hides
     * it (OWASP, "CSV injection"). A {@code '} in front makes the spreadsheet show it as text, and an
     * import (#147) can take it off again. Then a cell that holds the separator, a double quote or a
     * line break goes in double quotes, with its own double quotes doubled.
     */
    String text(String value) {
        String cell = startsAFormula(value) ? "'" + value : value;
        if (cell.indexOf(language.separator()) < 0
                && cell.indexOf('"') < 0
                && cell.indexOf('\n') < 0
                && cell.indexOf('\r') < 0) {
            return cell;
        }
        return '"' + cell.replace("\"", "\"\"") + '"';
    }

    private static boolean startsAFormula(String value) {
        if (value.isEmpty()) {
            return false;
        }
        return switch (value.charAt(0)) {
            case '=', '+', '-', '@', '\t', '\r' -> true;
            default -> false;
        };
    }
}
