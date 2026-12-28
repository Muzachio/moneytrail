package io.github.muzachio.moneytrail.imports.internal;

import io.github.muzachio.moneytrail.imports.internal.CsvRecords.CsvRecord;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * An uploaded file as a table: what its bytes say about themselves, before anyone says what the
 * columns hold. It is read again from the bytes every time, which takes milliseconds, so nothing it
 * works out has to be stored.
 *
 * @param rows the records under the column names, whatever their number of cells
 */
record Statement(Encoding encoding, Separator separator, List<String> columns, List<CsvRecord> rows) {

    static final int MAX_BYTES = 1024 * 1024;
    static final int MAX_ROWS = 5_000;

    /** What a bank may write above the column names: the account, the period, a balance. */
    private static final int MAX_LINES_ABOVE = 100;

    private static final int MAX_RECORDS = MAX_LINES_ABOVE + 1 + MAX_ROWS;

    /** As many as a mapping can name (api/openapi.yaml, ImportColumn). */
    private static final int MAX_COLUMNS = 100;

    private static final char BYTE_ORDER_MARK = (char) 0xFEFF;
    private static final Charset WINDOWS_1252 = Charset.forName("windows-1252");

    enum Encoding {
        UTF_8,
        WINDOWS_1252
    }

    private record Text(Encoding encoding, String value) {}

    /** The records a separator gives, and how many cells most of them have. */
    private record Table(Separator separator, List<CsvRecord> records, int width, int cells) {}

    Statement {
        columns = List.copyOf(columns);
        rows = List.copyOf(rows);
    }

    /** @throws ImportException when the file is not a statement, with the code that says why */
    static Statement read(byte[] file) {
        Text text = decode(file);
        Table table = split(text.value());
        if (table == null) {
            throw ImportException.fileUnreadable();
        }
        int header = headerOf(table);
        List<CsvRecord> rows =
                table.records().subList(header + 1, table.records().size());
        if (rows.isEmpty()) {
            throw ImportException.fileEmpty();
        }
        if (rows.size() > MAX_ROWS || table.records().size() > MAX_RECORDS) {
            throw ImportException.tooManyRows(MAX_ROWS);
        }
        List<String> columns = table.records().get(header).cells();
        if (columns.size() > MAX_COLUMNS) {
            throw ImportException.fileUnreadable();
        }
        return new Statement(text.encoding(), table.separator(), columns, rows);
    }

    /**
     * Text in Windows-1252 with any accent is almost never valid UTF-8, so UTF-8 is tried first and
     * strictly. A NUL is in no text: the file is a spreadsheet, or UTF-16.
     */
    private static Text decode(byte[] file) {
        Optional<Text> text = decode(file, StandardCharsets.UTF_8)
                .map(utf8 -> new Text(
                        Encoding.UTF_8,
                        !utf8.isEmpty() && utf8.charAt(0) == BYTE_ORDER_MARK ? utf8.substring(1) : utf8))
                .or(() -> decode(file, WINDOWS_1252).map(ansi -> new Text(Encoding.WINDOWS_1252, ansi)));
        return text.filter(found -> found.value().indexOf('\0') < 0).orElseThrow(ImportException::fileUnreadable);
    }

    private static Optional<String> decode(byte[] file, Charset charset) {
        try {
            return Optional.of(charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(file))
                    .toString());
        } catch (CharacterCodingException notInThisCharset) {
            return Optional.empty();
        }
    }

    /**
     * The separator whose most common number of columns covers the most cells of the file. A wrong
     * one, such as the comma of the decimals in a file split by semicolons, gives fewer columns, and
     * lines above the column names have fewer cells than the rows. Null when none gives two columns.
     */
    private static @Nullable Table split(String text) {
        Table best = null;
        for (Separator separator : Separator.values()) {
            List<CsvRecord> records = CsvRecords.split(text, separator, MAX_RECORDS + 1);
            Map<Integer, Integer> recordsOfWidth = new HashMap<>();
            records.forEach(found -> recordsOfWidth.merge(found.cells().size(), 1, Integer::sum));
            for (Map.Entry<Integer, Integer> width : recordsOfWidth.entrySet()) {
                int cells = width.getKey() * width.getValue();
                if (width.getKey() > 1 && (best == null || cells > best.cells())) {
                    best = new Table(separator, records, width.getKey(), cells);
                }
            }
        }
        return best;
    }

    /**
     * Where the column names are: above the first row that looks like a transaction, the record with
     * the most filled cells. A spreadsheet saved as CSV pads the lines above them to the same number
     * of cells, so counting the cells alone would take the first of those lines.
     *
     * <p>A transaction may have more cells than the others, from a separator in its description, and
     * would pass for the column names. One with fewer may be the period and the balance above them.
     *
     * <p>A file that starts with a transaction is refused instead of taking that one as the column
     * names, which would lose it without a word.
     */
    private static int headerOf(Table table) {
        List<CsvRecord> records = table.records();
        int header = -1;
        int most = 1;
        for (int i = 0; i < records.size(); i++) {
            CsvRecord found = records.get(i);
            if (found.cells().size() >= table.width() && looksLikeATransaction(found)) {
                break;
            }
            if (found.filledCells() > most) {
                header = i;
                most = found.filledCells();
            }
        }
        if (header < 0) {
            throw ImportException.headerMissing();
        }
        return header;
    }

    private static boolean looksLikeATransaction(CsvRecord found) {
        return found.cells().stream().anyMatch(DateFormat::looksLikeOne)
                && found.cells().stream()
                        .filter(cell -> !DateFormat.looksLikeOne(cell))
                        .anyMatch(cell -> DecimalSeparator.COMMA.read(cell).isPresent()
                                || DecimalSeparator.POINT.read(cell).isPresent());
    }

    /**
     * The row's cells, one for each column, or empty when it has another number of them. Blank cells
     * past the last column are left out, and a row may leave out the ones of columns with no name:
     * some banks end the column names or the rows, not both, with a separator.
     */
    Optional<List<String>> cellsOf(CsvRecord row) {
        List<String> cells = row.cells();
        int width = columns.size();
        if (cells.size() > width) {
            boolean blank = cells.subList(width, cells.size()).stream().allMatch(String::isBlank);
            return blank ? Optional.of(cells.subList(0, width)) : Optional.empty();
        }
        if (cells.size() < width) {
            boolean unnamed = columns.subList(cells.size(), width).stream().allMatch(String::isBlank);
            if (!unnamed) {
                return Optional.empty();
            }
            String[] padded = new String[width];
            for (int i = 0; i < width; i++) {
                padded[i] = i < cells.size() ? cells.get(i) : "";
            }
            return Optional.of(List.of(padded));
        }
        return Optional.of(cells);
    }

    /** Every cell of a column, in the rows that have it. */
    List<String> column(int column) {
        return rows.stream()
                .flatMap(row -> cellsOf(row).stream())
                .map(cells -> cells.get(column))
                .toList();
    }
}
