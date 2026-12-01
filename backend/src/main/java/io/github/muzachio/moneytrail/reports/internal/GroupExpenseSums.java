package io.github.muzachio.moneytrail.reports.internal;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The one query of a group's spending report (#133, ADR-0017). It reads the ledger's entries and the
 * {@code groups} module's tables for what an expense is, and never writes either.
 *
 * <p>It adds up the expenses' splits, not the postings: a split is each member's share of an expense
 * (V16), its shares always add up to the expense's amount (CLAUDE.md), and only an expense has one.
 * So a payment between members, which has no split, adds nothing without a special case, and the
 * signed-in member's part is their own rows. An expense counts as it is now: a reversed version is
 * left out, and a reversal has no split of its own, so an edit (a reversal plus the corrected
 * version) counts only the correction.
 */
@Repository
class GroupExpenseSums {

    private final JdbcClient jdbc;

    GroupExpenseSums(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * One row per calendar month and category with expenses in the group's ledger, in {@code month}
     * only or in every month when it is absent. The ledger and days are what the index on {@code
     * (ledger_id, occurred_on, id)} (V10) reads, and the unique {@code reverses_entry_id} finds a
     * reversal. The sums are {@code numeric} in Postgres; one that no longer fits a {@code long}
     * throws ArithmeticException instead of coming back wrong.
     */
    List<GroupExpenseSum> byMonthAndCategory(UUID ledgerId, UUID userId, @Nullable YearMonth month) {
        String period = month == null ? "" : "AND entry.occurred_on BETWEEN :from AND :to";
        var query = jdbc.sql("""
                        SELECT date_trunc('month', entry.occurred_on::timestamp)::date AS month,
                               category.category AS category_key,
                               own.id AS group_category_id, own.name, own.icon,
                               sum(split.share_minor) AS spending_minor,
                               coalesce(sum(split.share_minor) FILTER (WHERE split.user_id = :userId), 0)
                                   AS my_share_minor
                        FROM journal_entries entry
                        JOIN expense_categories category ON category.entry_id = entry.id
                        JOIN expense_splits split ON split.entry_id = entry.id
                        LEFT JOIN group_categories own ON own.id = category.group_category_id
                        WHERE entry.ledger_id = :ledgerId
                          %s
                          AND NOT EXISTS (
                              SELECT 1 FROM journal_entries reversal WHERE reversal.reverses_entry_id = entry.id)
                        GROUP BY 1, category.category, own.id, own.name, own.icon""".formatted(period)).param("ledgerId", ledgerId).param("userId", userId);
        if (month != null) {
            query = query.param("from", month.atDay(1)).param("to", month.atEndOfMonth());
        }
        return query.query((rs, rowNum) -> new GroupExpenseSum(
                        YearMonth.from(rs.getObject("month", LocalDate.class)),
                        rs.getString("category_key"),
                        rs.getObject("group_category_id", UUID.class),
                        rs.getString("name"),
                        rs.getString("icon"),
                        rs.getBigDecimal("spending_minor").longValueExact(),
                        rs.getBigDecimal("my_share_minor").longValueExact()))
                .list();
    }

    /**
     * A category's expenses in one month: a known key, or a group's own category with its name and
     * icon now, one of the two.
     */
    record GroupExpenseSum(
            YearMonth month,
            @Nullable String categoryKey,
            @Nullable UUID groupCategoryId,
            @Nullable String name,
            @Nullable String icon,
            long spendingMinor,
            long myShareMinor) {}
}
