package io.github.muzachio.moneytrail.groups.internal;

import io.github.muzachio.moneytrail.groups.ExpenseCategory;
import io.github.muzachio.moneytrail.groups.KnownExpenseCategory;
import io.github.muzachio.moneytrail.groups.internal.Split.MemberShare;
import io.github.muzachio.moneytrail.shared.Money;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Currency;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * What the ledger does not keep of a group's expenses, and only this module writes: their splits
 * ({@code expense_splits}, V16) and their categories ({@code expense_categories}, V18 and V23).
 */
@Repository
class ExpenseStore {

    private final JdbcClient jdbc;

    ExpenseStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Stores what the expense posted as {@code entryId} was for: a known key, or a group's category. */
    void insertCategory(UUID entryId, ExpenseCategory category) {
        jdbc.sql("""
                        INSERT INTO expense_categories (entry_id, category, group_category_id)
                        VALUES (:entryId, :category, :groupCategoryId)""")
                .param("entryId", entryId)
                .param("category", category.key())
                .param("groupCategoryId", category.groupCategoryId())
                .update();
    }

    /**
     * The categories of the entries that are expenses; an entry with none, such as a reversal, is not in
     * the map. A group's own category comes with its name and icon now, so an expense shows a rename.
     */
    Map<UUID, ExpenseCategory> categoriesOf(Collection<UUID> entryIds) {
        if (entryIds.isEmpty()) {
            return Map.of();
        }
        record Row(UUID entryId, ExpenseCategory category) {}
        Map<UUID, ExpenseCategory> categories = new HashMap<>();
        jdbc.sql("""
                        SELECT expense.entry_id, expense.category, own.id, own.name, own.icon
                        FROM expense_categories expense
                        LEFT JOIN group_categories own ON own.id = expense.group_category_id
                        WHERE expense.entry_id IN (:entryIds)""")
                .param("entryIds", entryIds)
                .query((rs, rowNum) -> {
                    String key = rs.getString("category");
                    ExpenseCategory category = key != null
                            ? ExpenseCategory.known(KnownExpenseCategory.ofKey(key))
                            : ExpenseCategory.own(
                                    rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("icon"));
                    return new Row(rs.getObject("entry_id", UUID.class), category);
                })
                .list()
                .forEach(row -> categories.put(row.entryId(), row.category()));
        return categories;
    }

    /** Stores the split of the expense posted as {@code entryId}, a share of zero included. */
    void insertSplit(UUID entryId, Split split) {
        for (MemberShare share : split.shares()) {
            jdbc.sql("""
                            INSERT INTO expense_splits (entry_id, user_id, method, input_value, share_minor)
                            VALUES (:entryId, :userId, :method, :input, :share)""")
                    .param("entryId", entryId)
                    .param("userId", share.memberId())
                    .param("method", split.method().name())
                    .param("input", share.input())
                    .param("share", share.share().minor())
                    .update();
        }
    }

    /**
     * The splits of the entries that are expenses; an entry with no split, such as a reversal, is not
     * in the map. The shares come in the order of the members' ids as text, as {@link Splits} makes
     * them.
     */
    Map<UUID, Split> splitsOf(Collection<UUID> entryIds, Currency currency) {
        if (entryIds.isEmpty()) {
            return Map.of();
        }
        record Row(UUID entryId, SplitMethod method, MemberShare share) {}
        List<Row> rows = jdbc.sql("""
                        SELECT entry_id, user_id, method, input_value, share_minor
                        FROM expense_splits
                        WHERE entry_id IN (:entryIds)""")
                .param("entryIds", entryIds)
                .query((rs, rowNum) -> new Row(
                        rs.getObject("entry_id", UUID.class),
                        SplitMethod.valueOf(rs.getString("method")),
                        new MemberShare(
                                rs.getObject("user_id", UUID.class),
                                rs.getLong("input_value"),
                                new Money(rs.getLong("share_minor"), currency))))
                .list();
        Map<UUID, List<Row>> byEntry = new LinkedHashMap<>();
        rows.forEach(row -> byEntry.computeIfAbsent(row.entryId(), entryId -> new ArrayList<>())
                .add(row));
        Map<UUID, Split> splits = new HashMap<>();
        byEntry.forEach((entryId, split) -> {
            List<MemberShare> shares = split.stream()
                    .map(Row::share)
                    .sorted(Comparator.comparing(share -> share.memberId().toString()))
                    .toList();
            Money total = shares.stream().map(MemberShare::share).reduce(Money.zero(currency), Money::plus);
            splits.put(entryId, new Split(split.getFirst().method(), total, shares));
        });
        return splits;
    }
}
