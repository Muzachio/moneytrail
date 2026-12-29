package io.github.muzachio.moneytrail.imports.internal;

import io.github.muzachio.moneytrail.imports.internal.CsvRecords.CsvRecord;
import io.github.muzachio.moneytrail.personal.TransactionType;
import io.github.muzachio.moneytrail.shared.Money;
import io.github.muzachio.moneytrail.shared.TypedText;
import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

/** A row of a statement as its mapping reads it. */
sealed interface StatementRow {

    /** The line of the file it starts on, from 1, which no other row has. */
    int line();

    /**
     * @param amountMinor in cents, below zero for money out and never zero
     * @param category what the category column says, empty when there is none
     */
    record Read(int line, LocalDate occurredOn, String description, long amountMinor, String category)
            implements StatementRow {

        /** How much moved, in either direction. */
        Money amount() {
            return new Money(Math.abs(amountMinor), CURRENCY);
        }

        /** What it is until the person says it is a transfer. */
        TransactionType type() {
            return amountMinor < 0 ? TransactionType.EXPENSE : TransactionType.INCOME;
        }
    }

    record Unreadable(int line, Problem problem) implements StatementRow {}

    enum Problem {
        COLUMNS,
        DATE,
        DESCRIPTION,
        AMOUNT,
        ZERO_AMOUNT
    }

    /** The longest description a transaction takes (api/openapi.yaml, TransactionDescription). */
    int MAX_DESCRIPTION = 200;

    /** The personal ledger's currency, the only one until M4. */
    Currency CURRENCY = Currency.getInstance("EUR");

    /** The rows that can be recorded, in the same order. */
    static List<Read> readable(List<StatementRow> rows) {
        return rows.stream()
                .filter(Read.class::isInstance)
                .map(Read.class::cast)
                .toList();
    }

    static List<StatementRow> of(Statement statement, ColumnMapping mapping) {
        return statement.rows().stream().map(row -> of(statement, mapping, row)).toList();
    }

    private static StatementRow of(Statement statement, ColumnMapping mapping, CsvRecord row) {
        Optional<List<String>> found = statement.cellsOf(row);
        if (found.isEmpty()) {
            return new Unreadable(row.line(), Problem.COLUMNS);
        }
        List<String> cells = found.get();
        ColumnMapping.Columns columns = mapping.columns();
        Optional<LocalDate> day = mapping.dateFormat().read(cells.get(columns.date()));
        if (day.isEmpty()) {
            return new Unreadable(row.line(), Problem.DATE);
        }
        String description = shortened(text(cells.get(columns.description())));
        if (description.isEmpty()) {
            return new Unreadable(row.line(), Problem.DESCRIPTION);
        }
        OptionalLong amount = columns.amount().read(cells, mapping.decimalSeparator());
        if (amount.isEmpty()) {
            return new Unreadable(row.line(), Problem.AMOUNT);
        }
        if (amount.getAsLong() == 0) {
            return new Unreadable(row.line(), Problem.ZERO_AMOUNT);
        }
        Integer category = columns.category();
        return new Read(
                row.line(),
                day.get(),
                description,
                amount.getAsLong(),
                category == null ? "" : text(cells.get(category)));
    }

    /**
     * Text without the blanks around it, nor the {@code '} that the app's own export, and others, put
     * before a character that would make a spreadsheet run the cell as a formula.
     */
    private static String text(String cell) {
        String text = TypedText.strip(cell);
        boolean escaped = text.length() > 1 && text.charAt(0) == '\'' && "=+-@\t\r".indexOf(text.charAt(1)) >= 0;
        return escaped ? TypedText.strip(text.substring(1)) : text;
    }

    /** Never half of a character that takes two {@code char}s, such as an emoji. */
    private static String shortened(String description) {
        if (description.length() <= MAX_DESCRIPTION) {
            return description;
        }
        int end = Character.isHighSurrogate(description.charAt(MAX_DESCRIPTION - 1))
                ? MAX_DESCRIPTION - 1
                : MAX_DESCRIPTION;
        return TypedText.strip(description.substring(0, end));
    }
}
