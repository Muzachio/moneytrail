package io.github.muzachio.moneytrail.personal.internal;

import io.github.muzachio.moneytrail.shared.Money;
import java.util.List;

/**
 * How the CSV export (api/openapi.yaml, {@code exportTransactions}) is written in each of the app's
 * languages: the separator, the decimal mark, the column names, the types and the known category
 * names. A spreadsheet in Portuguese reads the comma as its decimal mark, so it expects the columns
 * separated by semicolons instead, as Excel writes them.
 */
enum CsvLanguage {
    ENGLISH(
            ',',
            '.',
            List.of("Date", "Type", "Description", "Category", "Account", "Amount", "Currency"),
            "Expense",
            "Income",
            "Transfer"),
    PORTUGUESE(
            ';',
            ',',
            List.of("Data", "Tipo", "Descrição", "Categoria", "Conta", "Valor", "Moeda"),
            "Despesa",
            "Receita",
            "Transferência");

    private final char separator;
    private final char decimalMark;
    private final String header;
    private final String expense;
    private final String income;
    private final String transfer;

    CsvLanguage(
            char separator, char decimalMark, List<String> columns, String expense, String income, String transfer) {
        this.separator = separator;
        this.decimalMark = decimalMark;
        // Joined here: an enum keeps no list, which could be changed. No column name needs escaping.
        this.header = String.join(String.valueOf(separator), columns);
        this.expense = expense;
        this.income = income;
        this.transfer = transfer;
    }

    char separator() {
        return separator;
    }

    /** The column names, joined by the separator. */
    String header() {
        return header;
    }

    String type(UserTransaction.Type type) {
        return switch (type) {
            case EXPENSE -> expense;
            case INCOME -> income;
            case TRANSFER -> transfer;
        };
    }

    /** As the app shows a known name in this language. */
    String name(KnownName name) {
        return switch (this) {
            case ENGLISH -> name.english();
            case PORTUGUESE -> name.portuguese();
        };
    }

    /**
     * Every decimal of the currency, a minus sign for money out and no thousands separator, which a
     * spreadsheet would read as text: −1 874,99 € is {@code -1874,99} in Portuguese. Written from the
     * minor units with integer arithmetic only, so no amount is ever rounded.
     */
    String amount(Money money) {
        long minor = money.minor();
        // Math.absExact refuses only Long.MIN_VALUE, which no amount reaches: the ledger keeps sums in range.
        String units = Long.toString(Math.absExact(minor));
        String sign = minor < 0 ? "-" : "";
        // Pseudo-currencies such as XXX have none (-1).
        int decimals = Math.max(0, money.currency().getDefaultFractionDigits());
        if (decimals == 0) {
            return sign + units;
        }
        String padded = "0".repeat(Math.max(0, decimals + 1 - units.length())) + units;
        int point = padded.length() - decimals;
        return sign + padded.substring(0, point) + decimalMark + padded.substring(point);
    }
}
