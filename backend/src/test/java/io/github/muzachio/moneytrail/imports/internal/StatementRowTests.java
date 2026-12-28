package io.github.muzachio.moneytrail.imports.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.muzachio.moneytrail.imports.internal.ColumnMapping.AmountColumns;
import io.github.muzachio.moneytrail.imports.internal.ColumnMapping.AmountColumns.DebitAndCredit;
import io.github.muzachio.moneytrail.imports.internal.ColumnMapping.AmountColumns.Signed;
import io.github.muzachio.moneytrail.imports.internal.ColumnMapping.Columns;
import io.github.muzachio.moneytrail.imports.internal.ColumnMapping.Sign;
import io.github.muzachio.moneytrail.imports.internal.StatementRow.Problem;
import io.github.muzachio.moneytrail.imports.internal.StatementRow.Read;
import io.github.muzachio.moneytrail.imports.internal.StatementRow.Unreadable;
import io.github.muzachio.moneytrail.personal.TransactionType;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A statement's rows by its mapping, and the hashes that find them again. */
class StatementRowTests {

    private static final LocalDate DAY = LocalDate.of(2026, 11, 5);

    @Test
    void readsASignedColumnWhicheverSignIsMoneyOut() {
        String file = "Date;Description;Amount\n05-11-2026;Bakery;-1,20\n05-11-2026;Refund;3,00\n";

        assertThat(rows(file, new Signed(2, Sign.MINUS)))
                .containsExactly(new Read(2, DAY, "Bakery", -120, ""), new Read(3, DAY, "Refund", 300, ""));
        assertThat(rows(file, new Signed(2, Sign.PLUS)))
                .containsExactly(new Read(2, DAY, "Bakery", 120, ""), new Read(3, DAY, "Refund", -300, ""));
    }

    @Test
    void readsADebitAndACreditColumn() {
        assertThat(rows("""
                        Date;Description;Debit;Credit
                        05-11-2026;Bakery;1,20;
                        05-11-2026;Bakery with a sign;-1,20;0,00
                        05-11-2026;Salary;;1.000,00
                        05-11-2026;Both;1,20;1,20
                        05-11-2026;Neither;;
                        05-11-2026;Credit below zero;;-5,00
                        05-11-2026;Nothing moved;0,00;0,00
                        """, new DebitAndCredit(2, 3)))
                .containsExactly(
                        new Read(2, DAY, "Bakery", -120, ""),
                        new Read(3, DAY, "Bakery with a sign", -120, ""),
                        new Read(4, DAY, "Salary", 100_000, ""),
                        new Unreadable(5, Problem.AMOUNT),
                        new Unreadable(6, Problem.AMOUNT),
                        new Unreadable(7, Problem.AMOUNT),
                        new Unreadable(8, Problem.ZERO_AMOUNT));
    }

    @Test
    void refusesARowItCannotReadWithoutStoppingTheOthers() {
        assertThat(rows("""
                        Date;Description;Amount
                        31-02-2026;Bakery;-1,20
                        05-11-2026; ;-1,20
                        05-11-2026;Bakery;1,205
                        05-11-2026;Bakery;-1,20
                        Total;-1,20
                        """, new Signed(2, Sign.MINUS)))
                .containsExactly(
                        new Unreadable(2, Problem.DATE),
                        new Unreadable(3, Problem.DESCRIPTION),
                        new Unreadable(4, Problem.AMOUNT),
                        new Read(5, DAY, "Bakery", -120, ""),
                        new Unreadable(6, Problem.COLUMNS));
    }

    @Test
    void takesOffTheQuoteThatKeepsASpreadsheetFromRunningTheCell() {
        String file =
                "Date;Description;Amount\n05-11-2026;'=1+1;-1,20\n05-11-2026;'70s bar;-1,20\n05-11-2026;-;-1,20\n";

        assertThat(rows(file, new Signed(2, Sign.MINUS)))
                .extracting(row -> ((Read) row).description())
                .containsExactly("=1+1", "'70s bar", "-");
    }

    @Test
    void cutsALongDescriptionWithoutSplittingACharacter() {
        String emoji = Character.toString(0x1F950);
        String file = "Date;Description;Amount\n05-11-2026;" + "a".repeat(199) + emoji + ";-1,20\n05-11-2026;"
                + "b".repeat(250) + ";-1,20\n";

        assertThat(rows(file, new Signed(2, Sign.MINUS)))
                .extracting(row -> ((Read) row).description())
                .containsExactly("a".repeat(199), "b".repeat(200));
    }

    @Test
    void takesMoneyOutAsAnExpenseAndMoneyInAsAnIncome() {
        assertThat(new Read(2, DAY, "Bakery", -120, "").type()).isEqualTo(TransactionType.EXPENSE);
        assertThat(new Read(2, DAY, "Refund", 120, "").type()).isEqualTo(TransactionType.INCOME);
    }

    @Test
    void refusesAColumnUsedTwiceOrNotInTheFile() {
        assertThatThrownBy(() -> new Columns(0, 1, new Signed(1, Sign.MINUS), null))
                .extracting("code")
                .isEqualTo("bad_request");
        Statement statement = statement("Date;Description;Amount\n05-11-2026;Bakery;-1,20\n");
        assertThatThrownBy(() ->
                        ColumnMapping.of(statement, new Columns(0, 1, new Signed(2, Sign.MINUS), 3), null, null))
                .extracting("code")
                .isEqualTo("import_column_not_found");
    }

    /** Two equal coffees on one day are two rows, and the same two rows in next month's file. */
    @Test
    void hashesARowByItsContentAndItsPlaceAmongIdenticalOnes() {
        Read coffee = new Read(2, DAY, "COFFEE  corner", -120, "");
        Read again = new Read(9, DAY, "Coffee Corner ", -120, "Food");
        Read tea = new Read(3, DAY, "Tea", -120, "");

        List<String> hashes = Hashes.ofRows(List.of(coffee, tea, again));
        assertThat(hashes).doesNotHaveDuplicates().allMatch(hash -> hash.matches("[0-9a-f]{64}"));
        assertThat(Hashes.ofRows(List.of(again, coffee))).containsExactly(hashes.get(0), hashes.get(2));
        assertThat(Hashes.ofRows(List.of(new Read(2, DAY.plusDays(1), "Coffee corner", -120, ""))))
                .doesNotContainAnyElementsOf(hashes);
        assertThat(Hashes.ofRows(List.of(new Read(2, DAY, "Coffee corner", 120, ""))))
                .doesNotContainAnyElementsOf(hashes);
    }

    @Test
    void hashesColumnNamesWithoutMixingThemUp() {
        assertThat(Hashes.ofColumns(List.of("Date ", "AMOUNT"))).isEqualTo(Hashes.ofColumns(List.of("date", "Amount")));
        assertThat(Hashes.ofColumns(List.of("ab", "c"))).isNotEqualTo(Hashes.ofColumns(List.of("a", "bc")));
        assertThat(Hashes.ofColumns(List.of("a", ""))).isNotEqualTo(Hashes.ofColumns(List.of("a")));
    }

    private static List<StatementRow> rows(String file, AmountColumns amount) {
        Statement statement = statement(file);
        return StatementRow.of(statement, ColumnMapping.of(statement, new Columns(0, 1, amount, null), null, null));
    }

    private static Statement statement(String file) {
        return Statement.read(file.getBytes(StandardCharsets.UTF_8));
    }
}
