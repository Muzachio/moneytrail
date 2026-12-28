package io.github.muzachio.moneytrail.imports.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What {@code imports} keeps of a statement once its file is gone (ADR-0021): SHA-256 hashes, in
 * hexadecimal here, which find the same row, description or column names again without holding them.
 *
 * <p>Changing what goes into one makes every hash stored before stop matching.
 */
final class Hashes {

    private Hashes() {}

    /**
     * A hash for each row, in their order: its day, its amount, its description and its place among
     * the identical rows before it, so two equal coffees on one day are two rows, and the same two in
     * the next file.
     */
    static List<String> ofRows(List<StatementRow.Read> rows) {
        Map<String, Integer> seen = new HashMap<>();
        List<String> hashes = new ArrayList<>(rows.size());
        for (StatementRow.Read row : rows) {
            String content = row.occurredOn() + "\n" + row.amountMinor() + "\n" + normalised(row.description());
            int place = seen.merge(content, 1, Integer::sum);
            hashes.add(sha256(place + "\n" + content));
        }
        return hashes;
    }

    static String ofDescription(String description) {
        return sha256(normalised(description));
    }

    /** Of the column names, each with its length, so that no two lists of names are written alike. */
    static String ofColumns(List<String> columns) {
        StringBuilder names = new StringBuilder();
        for (String column : columns) {
            String name = normalised(column);
            names.append(name.length()).append(':').append(name);
        }
        return sha256(names.toString());
    }

    /** The same text to a person: case and the number of spaces do not count. */
    private static String normalised(String text) {
        StringBuilder normalised = new StringBuilder();
        boolean space = false;
        for (char c : text.toLowerCase(Locale.ROOT).toCharArray()) {
            if (Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                space = true;
            } else {
                if (space && !normalised.isEmpty()) {
                    normalised.append(' ');
                }
                space = false;
                normalised.append(c);
            }
        }
        return normalised.toString();
    }

    private static String sha256(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            // Every Java runtime must provide SHA-256.
            throw new IllegalStateException(e);
        }
    }
}
