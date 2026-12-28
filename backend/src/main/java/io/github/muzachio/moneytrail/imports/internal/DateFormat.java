package io.github.muzachio.moneytrail.imports.internal;

import io.github.muzachio.moneytrail.shared.TypedText;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The order of a date's parts. What is between them does not matter, as long as it is the same
 * twice. When two read as many dates of a file, the first one here is taken: in Portugal the day
 * comes before the month.
 */
enum DateFormat {
    DAY_MONTH_YEAR("(?<day>\\d{1,2})([-/.])(?<month>\\d{1,2})\\2(?<year>\\d{4}|\\d{2})"),
    MONTH_DAY_YEAR("(?<month>\\d{1,2})([-/.])(?<day>\\d{1,2})\\2(?<year>\\d{4}|\\d{2})"),
    // With nothing between the parts, all eight digits: 202611 is a number.
    YEAR_MONTH_DAY("(?=(?:19|20)\\d{6}|\\d{4}[-/.])(?<year>\\d{4})([-/.]?)(?<month>\\d{1,2})\\2(?<day>\\d{1,2})");

    // 25-11-2026 14:03 and 2026-11-25T14:03:22Z: some banks write when, and only the day is kept.
    private static final String TIME = "(?:[ T]+\\d{1,2}:\\d{2}.*)?";

    // Outside these years a cell is a number that happens to look like a date, or a typing mistake.
    private static final int FIRST_YEAR = 1900;
    private static final int LAST_YEAR = 2100;

    private final Pattern pattern;

    DateFormat(String parts) {
        this.pattern = Pattern.compile(parts + TIME);
    }

    /** Empty when the cell is not a date in this format, or is a day no month has. */
    Optional<LocalDate> read(String cell) {
        Matcher date = pattern.matcher(TypedText.strip(cell));
        if (!date.matches()) {
            return Optional.empty();
        }
        int year = Integer.parseInt(date.group("year"));
        if (date.group("year").length() == 2) {
            year += 2000;
        }
        if (year < FIRST_YEAR || year > LAST_YEAR) {
            return Optional.empty();
        }
        try {
            return Optional.of(
                    LocalDate.of(year, Integer.parseInt(date.group("month")), Integer.parseInt(date.group("day"))));
        } catch (DateTimeException noSuchDay) {
            return Optional.empty();
        }
    }

    /** Written as a date in some format, even if it is a day that does not exist. */
    static boolean looksLikeOne(String cell) {
        String text = TypedText.strip(cell);
        for (DateFormat format : values()) {
            if (format.pattern.matcher(text).matches()) {
                return true;
            }
        }
        return false;
    }

    /** The format that reads the most of these cells. */
    static DateFormat guess(Collection<String> cells) {
        DateFormat best = DAY_MONTH_YEAR;
        long most = 0;
        for (DateFormat format : values()) {
            long read =
                    cells.stream().filter(cell -> format.read(cell).isPresent()).count();
            if (read > most) {
                best = format;
                most = read;
            }
        }
        return best;
    }
}
