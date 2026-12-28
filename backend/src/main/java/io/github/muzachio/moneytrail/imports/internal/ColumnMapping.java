package io.github.muzachio.moneytrail.imports.internal;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalLong;
import org.jspecify.annotations.Nullable;

/** What the columns of a statement hold, and how its dates and amounts are written. */
record ColumnMapping(Columns columns, DateFormat dateFormat, DecimalSeparator decimalSeparator) {

    /** Which amounts of a signed column are money out. */
    enum Sign {
        MINUS,
        PLUS
    }

    /** Where the amount is: in one column with its sign, or in one for money out and one for money in. */
    sealed interface AmountColumns {

        record Signed(int column, Sign moneyOut) implements AmountColumns {}

        record DebitAndCredit(int debit, int credit) implements AmountColumns {}

        default List<Integer> all() {
            return switch (this) {
                case Signed signed -> List.of(signed.column());
                case DebitAndCredit both -> List.of(both.debit(), both.credit());
            };
        }

        /**
         * The row's amount in cents, below zero for money out, whatever sign the bank gave it; empty
         * when there is none or it cannot be read.
         *
         * <p>Of a debit and a credit column one is blank or zero. A debit may carry a minus sign; a
         * credit with one could be either, so it is not guessed.
         */
        default OptionalLong read(List<String> cells, DecimalSeparator decimalSeparator) {
            return switch (this) {
                case Signed(int column, Sign moneyOut) -> {
                    OptionalLong amount = decimalSeparator.read(cells.get(column));
                    yield amount.isPresent() && moneyOut == Sign.PLUS ? OptionalLong.of(-amount.getAsLong()) : amount;
                }
                case DebitAndCredit(int debit, int credit) -> {
                    OptionalLong out = readOrZero(cells.get(debit), decimalSeparator);
                    OptionalLong in = readOrZero(cells.get(credit), decimalSeparator);
                    boolean bothBlank =
                            cells.get(debit).isBlank() && cells.get(credit).isBlank();
                    boolean clear = out.isPresent()
                            && in.isPresent()
                            && !bothBlank
                            && (out.getAsLong() == 0 || in.getAsLong() == 0)
                            && in.getAsLong() >= 0;
                    yield clear ? OptionalLong.of(in.getAsLong() - Math.abs(out.getAsLong())) : OptionalLong.empty();
                }
            };
        }

        private static OptionalLong readOrZero(String cell, DecimalSeparator decimalSeparator) {
            return cell.isBlank() ? OptionalLong.of(0) : decimalSeparator.read(cell);
        }
    }

    /** The columns, by their place in the file from 0. */
    record Columns(
            int date,
            int description,
            AmountColumns amount,
            @Nullable Integer category) {

        Columns {
            List<Integer> all = all(date, description, amount, category);
            if (new HashSet<>(all).size() < all.size()) {
                throw ImportException.badRequest("Each column of the file can hold one thing only.");
            }
        }

        Collection<Integer> all() {
            return all(date, description, amount, category);
        }

        private static List<Integer> all(int date, int description, AmountColumns amount, @Nullable Integer category) {
            List<Integer> all = new ArrayList<>(amount.all());
            all.add(date);
            all.add(description);
            if (category != null) {
                all.add(category);
            }
            return all;
        }
    }

    /**
     * The mapping of a statement's columns, with what the person did not say guessed from the cells of
     * the columns they chose.
     *
     * @throws ImportException when a column is not in the file
     */
    static ColumnMapping of(
            Statement statement,
            Columns columns,
            @Nullable DateFormat dateFormat,
            @Nullable DecimalSeparator decimalSeparator) {
        for (int column : columns.all()) {
            if (column >= statement.columns().size()) {
                throw ImportException.columnNotFound(column, statement.columns().size());
            }
        }
        return new ColumnMapping(
                columns,
                dateFormat == null ? DateFormat.guess(statement.column(columns.date())) : dateFormat,
                decimalSeparator == null ? guessDecimalSeparator(statement, columns.amount()) : decimalSeparator);
    }

    /** When the amounts do not tell: a file split by commas would have to quote every decimal comma. */
    private static DecimalSeparator guessDecimalSeparator(Statement statement, AmountColumns amount) {
        List<String> cells = amount.all().stream()
                .flatMap(column -> statement.column(column).stream())
                .toList();
        return DecimalSeparator.guess(
                cells, statement.separator() == Separator.COMMA ? DecimalSeparator.POINT : DecimalSeparator.COMMA);
    }
}
