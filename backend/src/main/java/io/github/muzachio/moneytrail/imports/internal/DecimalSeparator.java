package io.github.muzachio.moneytrail.imports.internal;

import io.github.muzachio.moneytrail.shared.TypedText;
import java.util.Collection;
import java.util.OptionalLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The mark before the cents. Amounts go from text to cents with whole numbers only, never rounded. */
enum DecimalSeparator {
    COMMA(',', '.'),
    POINT('.', ',');

    private static final char MINUS_SIGN = (char) 0x2212;
    private static final char TYPOGRAPHIC_APOSTROPHE = (char) 0x2019;

    // Fifteen digits, cents included, fit a long and a JavaScript number.
    private static final int MOST_UNITS_DIGITS = 13;

    private final Pattern pattern;

    /**
     * An amount such as {@code -1.874,99}, with its thousands split by the same mark or not at all,
     * the sign before or after it, and the euro on either side. One or two decimals: with three it is
     * another separator's thousands, or not an amount of money.
     */
    DecimalSeparator(char decimal, char thousands) {
        this.pattern = Pattern.compile("(?<before>[-+]?) ?(?:€|EUR)? ?(?<inside>[-+]?) ?"
                + "(?<units>\\d+|\\d{1,3}(?<mark>[" + thousands + " '])\\d{3}(?:\\k<mark>\\d{3})*)"
                + "(?:[" + decimal + "](?<cents>\\d{1,2}))?"
                + " ?(?<after>-?) ?(?:€|EUR)?");
    }

    /** The amount in cents, below zero with a minus sign; empty when the cell is not an amount. */
    OptionalLong read(String cell) {
        Matcher amount = pattern.matcher(plain(cell));
        if (!amount.matches()) {
            return OptionalLong.empty();
        }
        String signs = amount.group("before") + amount.group("inside") + amount.group("after");
        String units = amount.group("units").replaceAll("\\D", "");
        if (signs.length() > 1 || units.length() > MOST_UNITS_DIGITS) {
            return OptionalLong.empty();
        }
        String cents = amount.group("cents");
        long minor = Long.parseLong(units) * 100;
        if (cents != null) {
            // 12,5 is 12,50.
            minor += Long.parseLong(cents) * (cents.length() == 1 ? 10 : 1);
        }
        return OptionalLong.of(signs.equals("-") ? -minor : minor);
    }

    /** The one that reads the most of these cells, or {@code otherwise} when both read as many. */
    static DecimalSeparator guess(Collection<String> cells, DecimalSeparator otherwise) {
        long commas = COMMA.countRead(cells);
        long points = POINT.countRead(cells);
        if (commas == points) {
            return otherwise;
        }
        return commas > points ? COMMA : POINT;
    }

    private long countRead(Collection<String> cells) {
        return cells.stream().filter(cell -> read(cell).isPresent()).count();
    }

    /** Every kind of space, minus sign and apostrophe as the one on a keyboard. */
    private static String plain(String cell) {
        StringBuilder plain = new StringBuilder();
        TypedText.strip(cell).chars().forEach(c -> {
            if (Character.isSpaceChar(c)) {
                plain.append(' ');
            } else if (c == MINUS_SIGN) {
                plain.append('-');
            } else if (c == TYPOGRAPHIC_APOSTROPHE) {
                plain.append('\'');
            } else {
                plain.append((char) c);
            }
        });
        return plain.toString();
    }
}
