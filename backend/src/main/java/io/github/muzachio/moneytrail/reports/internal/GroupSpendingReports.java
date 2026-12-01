package io.github.muzachio.moneytrail.reports.internal;

import io.github.muzachio.moneytrail.groups.GroupMembership;
import io.github.muzachio.moneytrail.groups.GroupMembership.GroupLedger;
import io.github.muzachio.moneytrail.reports.internal.GroupExpenseSums.GroupExpenseSum;
import io.github.muzachio.moneytrail.shared.Money;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A group's spending report (#133, ADR-0017): what its expenses add up to by category or by month,
 * and the signed-in member's part. The group's ledger comes from {@code groups} for a member only, so
 * no other group can be asked for: anyone else gets the same {@code 404} as every group endpoint.
 *
 * <p>One read-only transaction, so the sums and the categories' names come from the same moment.
 */
@Service
@Transactional(readOnly = true)
class GroupSpendingReports {

    /** As for a person's report (ReportPeriod): a report by month has at most 24 rows. */
    static final int MAX_MONTHS = ReportPeriod.MAX_MONTHS;

    private final GroupMembership membership;
    private final GroupExpenseSums sums;

    GroupSpendingReports(GroupMembership membership, GroupExpenseSums sums) {
        this.membership = membership;
        this.sums = sums;
    }

    GroupSpending byCategory(UUID groupId, UUID userId, @Nullable YearMonth month) {
        GroupLedger group = membership.ledger(groupId, userId);
        List<GroupExpenseSum> rows = sums.byMonthAndCategory(group.ledgerId(), userId, month);
        Map<CategoryId, CategoryPart> categories = new LinkedHashMap<>();
        for (GroupExpenseSum row : rows) {
            CategoryId id = new CategoryId(row.categoryKey(), row.groupCategoryId());
            CategoryPart part = categories.get(id);
            long spending = Math.addExact(
                    row.spendingMinor(), part == null ? 0 : part.spending().minor());
            long myShare = Math.addExact(
                    row.myShareMinor(), part == null ? 0 : part.myShare().minor());
            categories.put(
                    id,
                    new CategoryPart(
                            row.categoryKey(),
                            row.groupCategoryId(),
                            row.name(),
                            row.icon(),
                            money(spending, group.currency()),
                            money(myShare, group.currency())));
        }
        List<CategoryPart> parts = categories.values().stream()
                .filter(part -> part.spending().minor() > 0)
                .sorted(LARGEST_FIRST)
                .toList();
        return GroupSpending.of(group.currency(), rows, parts, List.of());
    }

    GroupSpending byMonth(UUID groupId, UUID userId, @Nullable YearMonth month) {
        GroupLedger group = membership.ledger(groupId, userId);
        List<GroupExpenseSum> rows = sums.byMonthAndCategory(group.ledgerId(), userId, month);
        TreeMap<YearMonth, long[]> byMonth = new TreeMap<>();
        for (GroupExpenseSum row : rows) {
            long[] totals = byMonth.computeIfAbsent(row.month(), key -> new long[2]);
            totals[0] = Math.addExact(totals[0], row.spendingMinor());
            totals[1] = Math.addExact(totals[1], row.myShareMinor());
        }
        List<YearMonth> months;
        if (month != null) {
            months = List.of(month);
        } else if (byMonth.isEmpty()) {
            months = List.of();
        } else {
            YearMonth last = byMonth.lastKey();
            // The latest 24 at most: an expense dated long ago must not make the reply as long.
            YearMonth first = byMonth.firstKey().isBefore(last.minusMonths(MAX_MONTHS - 1))
                    ? last.minusMonths(MAX_MONTHS - 1)
                    : byMonth.firstKey();
            months = Stream.iterate(first, m -> !m.isAfter(last), m -> m.plusMonths(1))
                    .toList();
        }
        List<MonthPart> parts = new ArrayList<>();
        for (YearMonth each : months) {
            long[] totals = byMonth.getOrDefault(each, new long[2]);
            parts.add(new MonthPart(each, money(totals[0], group.currency()), money(totals[1], group.currency())));
        }
        return GroupSpending.of(group.currency(), rows, List.of(), parts);
    }

    private static Money money(long minor, Currency currency) {
        return new Money(minor, currency);
    }

    /** Largest first; ties by the known category's key, known ones first, then by the group's category. */
    private static final Comparator<CategoryPart> LARGEST_FIRST = Comparator.comparingLong(
                    (CategoryPart part) -> part.spending().minor())
            .reversed()
            .thenComparing(part -> part.key() == null)
            .thenComparing(part -> Objects.requireNonNullElse(part.key(), ""))
            .thenComparing(part -> Objects.requireNonNullElse(part.groupCategoryId(), new UUID(0, 0)));

    private record CategoryId(
            @Nullable String key, @Nullable UUID groupCategoryId) {}

    /** The report: the totals of every month and category it covers, and one of the breakdowns. */
    record GroupSpending(Money spending, Money myShare, List<CategoryPart> categories, List<MonthPart> months) {

        static GroupSpending of(
                Currency currency, List<GroupExpenseSum> rows, List<CategoryPart> categories, List<MonthPart> months) {
            long spending = 0;
            long myShare = 0;
            for (GroupExpenseSum row : rows) {
                spending = Math.addExact(spending, row.spendingMinor());
                myShare = Math.addExact(myShare, row.myShareMinor());
            }
            return new GroupSpending(new Money(spending, currency), new Money(myShare, currency), categories, months);
        }
    }

    /** A category's part: a known key, or a group's own category with its name and icon now. */
    record CategoryPart(
            @Nullable String key,
            @Nullable UUID groupCategoryId,
            @Nullable String name,
            @Nullable String icon,
            Money spending,
            Money myShare) {}

    record MonthPart(YearMonth month, Money spending, Money myShare) {}
}
