package io.github.muzachio.moneytrail.imports.internal;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits a CSV text into records (RFC 4180): a cell in double quotes may hold the separator, line
 * breaks and doubled quotes. Any line end is taken. A quote in the middle of a cell, or one that
 * nothing closes, is a plain character, as banks that quote nothing write them.
 */
final class CsvRecords {

    /**
     * @param line the line of the file the record starts on, from 1: a quoted cell may span several
     */
    record CsvRecord(int line, List<String> cells) {

        CsvRecord {
            cells = List.copyOf(cells);
        }

        boolean isBlank() {
            return cells.stream().allMatch(String::isBlank);
        }

        int filledCells() {
            return (int) cells.stream().filter(cell -> !cell.isBlank()).count();
        }
    }

    private final String text;
    private final char separator;
    private int position;
    private int line = 1;

    private CsvRecords(String text, char separator) {
        this.text = text;
        this.separator = separator;
    }

    /**
     * The records with something in them.
     *
     * @param limit records to stop after, so a file of a million short lines is not split to its end
     */
    static List<CsvRecord> split(String text, Separator separator, int limit) {
        return new CsvRecords(text, separator.character()).split(limit);
    }

    private List<CsvRecord> split(int limit) {
        List<CsvRecord> records = new ArrayList<>();
        while (position < text.length() && records.size() < limit) {
            int startsOn = line;
            List<String> cells = new ArrayList<>();
            boolean more = true;
            while (more) {
                cells.add(cell());
                more = position < text.length() && text.charAt(position) == separator;
                if (more) {
                    position++;
                }
            }
            lineEnd();
            CsvRecord found = new CsvRecord(startsOn, cells);
            if (!found.isBlank()) {
                records.add(found);
            }
        }
        return records;
    }

    /** Reads up to the separator, the line end or the end of the text, and stops on it. */
    private String cell() {
        StringBuilder cell = new StringBuilder();
        if (position < text.length() && text.charAt(position) == '"') {
            int opensAt = position;
            int opensOn = line;
            position++;
            boolean open = true;
            while (open) {
                if (position >= text.length()) {
                    // Nothing closes it, so it is text: taking the rest of the file as one cell would
                    // hide every row after it.
                    position = opensAt;
                    line = opensOn;
                    cell.setLength(0);
                    break;
                }
                char c = text.charAt(position);
                if (c == '"') {
                    boolean doubled = position + 1 < text.length() && text.charAt(position + 1) == '"';
                    if (doubled) {
                        cell.append('"');
                    } else {
                        open = false;
                    }
                    position += doubled ? 2 : 1;
                } else if (c == '\r' || c == '\n') {
                    int start = position;
                    lineEnd();
                    cell.append(text, start, position);
                } else {
                    cell.append(c);
                    position++;
                }
            }
        }
        int start = position;
        while (position < text.length() && !endsACell(text.charAt(position))) {
            position++;
        }
        return cell.append(text, start, position).toString();
    }

    private boolean endsACell(char c) {
        return c == separator || c == '\r' || c == '\n';
    }

    /** Past one line end, if there is one here: CRLF, LF or CR. */
    private void lineEnd() {
        if (position >= text.length()) {
            return;
        }
        char c = text.charAt(position);
        if (c == '\r' || c == '\n') {
            position++;
            if (c == '\r' && position < text.length() && text.charAt(position) == '\n') {
                position++;
            }
            line++;
        }
    }
}
