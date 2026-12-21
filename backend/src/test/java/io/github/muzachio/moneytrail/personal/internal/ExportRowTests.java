package io.github.muzachio.moneytrail.personal.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.muzachio.moneytrail.ledger.Account;
import io.github.muzachio.moneytrail.ledger.AccountKind;
import io.github.muzachio.moneytrail.ledger.JournalEntry;
import io.github.muzachio.moneytrail.ledger.Posting;
import io.github.muzachio.moneytrail.shared.Money;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;

/** One row of the CSV export for each of the user's accounts a transaction moves. */
class ExportRowTests {

    private static final Currency EUR = Currency.getInstance("EUR");
    private static final LocalDate DAY = LocalDate.of(2026, 11, 29);

    private static final Account FOOD = account(AccountKind.EXPENSE, "food", "Food");
    private static final Account SALARY = account(AccountKind.INCOME, "salary", "Salary");
    private static final Account CHECKING = account(AccountKind.ASSET, "checking", "Everyday checking");
    private static final Account SAVINGS = account(AccountKind.ASSET, "savings", "Emergency fund");
    private static final Account CARD = account(AccountKind.LIABILITY, "credit-card", "Credit card");
    private static final Account GROUP = account(AccountKind.ASSET, "group", "Porto weekend");
    private static final Account OPENING_BALANCES = account(AccountKind.EQUITY, "opening-balances", "Opening");
    private static final Map<UUID, Account> ACCOUNTS =
            List.of(FOOD, SALARY, CHECKING, SAVINGS, CARD, GROUP, OPENING_BALANCES).stream()
                    .collect(Collectors.toMap(Account::id, Function.identity()));

    @Test
    void anExpenseTakesMoneyOutOfItsAccount() {
        JournalEntry groceries = entryOf(
                "Groceries", new Movement.Expense(FOOD.id(), CARD.id(), eur(3872), DAY, "Groceries").postings());

        assertThat(ExportRow.of(groceries, ACCOUNTS, null))
                .containsExactly(
                        new ExportRow(DAY, UserTransaction.Type.EXPENSE, "Groceries", FOOD.id(), CARD, eur(-3872)));
    }

    @Test
    void anIncomeBringsMoneyIntoItsAccount() {
        JournalEntry salary = entryOf(
                "Salary", new Movement.Income(SALARY.id(), CHECKING.id(), eur(187499), DAY, "Salary").postings());

        assertThat(ExportRow.of(salary, ACCOUNTS, null))
                .containsExactly(
                        new ExportRow(DAY, UserTransaction.Type.INCOME, "Salary", SALARY.id(), CHECKING, eur(187499)));
    }

    @Test
    void aTransferHasARowForTheAccountItLeavesThenForTheOneItReaches() {
        JournalEntry savings = entryOf(
                "Monthly savings",
                new Movement.Transfer(CHECKING.id(), SAVINGS.id(), eur(20000), DAY, "Monthly savings").postings());

        assertThat(ExportRow.of(savings, ACCOUNTS, null))
                .containsExactly(
                        new ExportRow(
                                DAY, UserTransaction.Type.TRANSFER, "Monthly savings", null, CHECKING, eur(-20000)),
                        new ExportRow(
                                DAY, UserTransaction.Type.TRANSFER, "Monthly savings", null, SAVINGS, eur(20000)));
    }

    @Test
    void forOneAccountOnlyItsRows() {
        JournalEntry savings = entryOf(
                "Monthly savings",
                new Movement.Transfer(CHECKING.id(), SAVINGS.id(), eur(20000), DAY, "Monthly savings").postings());

        assertThat(ExportRow.of(savings, ACCOUNTS, SAVINGS.id()))
                .extracting(ExportRow::account, ExportRow::amount)
                .containsExactly(Tuple.tuple(SAVINGS, eur(20000)));
    }

    /**
     * ADR-0015: the person paid 90.00 of a dinner whose share is 30.00. The rows say what left the
     * account and what the group now owes them, and add up to the 30.00 they spent.
     */
    @Test
    void theShareOfAGroupExpenseThePersonPaidHasARowForTheAccountAndOneForTheGroup() {
        JournalEntry dinner = entryOf(
                "Dinner",
                List.of(
                        new Posting(FOOD.id(), eur(3000)),
                        new Posting(CHECKING.id(), eur(-9000)),
                        new Posting(GROUP.id(), eur(6000))));

        List<ExportRow> rows = ExportRow.of(dinner, ACCOUNTS, null);

        assertThat(rows)
                .containsExactly(
                        new ExportRow(DAY, UserTransaction.Type.EXPENSE, "Dinner", FOOD.id(), CHECKING, eur(-9000)),
                        new ExportRow(DAY, UserTransaction.Type.EXPENSE, "Dinner", FOOD.id(), GROUP, eur(6000)));
        assertThat(rows.stream().map(ExportRow::amount).reduce(eur(0), Money::plus))
                .isEqualTo(eur(-3000));
    }

    @Test
    void theShareOfAGroupExpenseSomeoneElsePaidIsARowForTheGroup() {
        JournalEntry dinner =
                entryOf("Dinner", List.of(new Posting(FOOD.id(), eur(3000)), new Posting(GROUP.id(), eur(-3000))));

        assertThat(ExportRow.of(dinner, ACCOUNTS, null))
                .containsExactly(
                        new ExportRow(DAY, UserTransaction.Type.EXPENSE, "Dinner", FOOD.id(), GROUP, eur(-3000)));
    }

    /** The ledger query leaves opening balances out; one that came through would be a bug. */
    @Test
    void refusesAnEntryThatIsNotATransaction() {
        JournalEntry opening = entryOf(
                "Opening balance",
                List.of(new Posting(CHECKING.id(), eur(100000)), new Posting(OPENING_BALANCES.id(), eur(-100000))));

        assertThatThrownBy(() -> ExportRow.of(opening, ACCOUNTS, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(opening.id().toString());
    }

    private static JournalEntry entryOf(String description, List<Posting> postings) {
        return new JournalEntry(
                UUID.randomUUID(),
                UUID.randomUUID(),
                DAY,
                description,
                UUID.randomUUID(),
                Instant.now(),
                null,
                null,
                postings);
    }

    private static Money eur(long minor) {
        return new Money(minor, EUR);
    }

    private static Account account(AccountKind kind, String subtype, String name) {
        return new Account(UUID.randomUUID(), UUID.randomUUID(), kind, subtype, name, EUR, null);
    }
}
