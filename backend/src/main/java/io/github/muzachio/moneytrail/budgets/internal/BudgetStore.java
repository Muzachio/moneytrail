package io.github.muzachio.moneytrail.budgets.internal;

import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The limits, one row per change, and the alerts already handled (V31). */
@Repository
class BudgetStore {

    private final JdbcClient jdbc;

    BudgetStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * The limit each category had in a month, in minor units, by category id, which is the order the
     * categories were created in (UUIDv7). A category never limited until then, or whose budget was
     * removed by then, is left out.
     */
    Map<UUID, Long> limitsIn(UUID userId, YearMonth month) {
        Map<UUID, Long> limits = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT category_id, limit_minor
                        FROM (SELECT DISTINCT ON (category_id) category_id, limit_minor
                              FROM budgets
                              WHERE user_id = :userId AND from_month <= :month
                              ORDER BY category_id, from_month DESC) latest
                        WHERE limit_minor IS NOT NULL
                        ORDER BY category_id""").param("userId", userId).param("month", month.atDay(1)).query(rs -> {
            limits.put(rs.getObject("category_id", UUID.class), rs.getLong("limit_minor"));
        });
        return limits;
    }

    /** @param limitMinor null for no limit from this month on */
    void setFrom(UUID userId, UUID categoryId, YearMonth month, @Nullable Long limitMinor) {
        jdbc.sql("""
                        INSERT INTO budgets (user_id, category_id, from_month, limit_minor)
                        VALUES (:userId, :categoryId, :month, :limitMinor)
                        ON CONFLICT (user_id, category_id, from_month)
                        DO UPDATE SET limit_minor = excluded.limit_minor""")
                .param("userId", userId)
                .param("categoryId", categoryId)
                .param("month", month.atDay(1))
                .param("limitMinor", limitMinor)
                .update();
    }

    /**
     * Writes that a threshold was reached, and says whether this is the first time in the month. When
     * another transaction is writing the same row, it waits for that one to end before answering, so
     * only one of the two is ever the first.
     */
    boolean addAlert(UUID userId, UUID categoryId, YearMonth month, Threshold threshold) {
        int inserted = jdbc.sql("""
                        INSERT INTO budget_alerts (user_id, category_id, month, threshold)
                        VALUES (:userId, :categoryId, :month, :threshold)
                        ON CONFLICT DO NOTHING""")
                .param("userId", userId)
                .param("categoryId", categoryId)
                .param("month", month.atDay(1))
                .param("threshold", threshold.percent())
                .update();
        return inserted == 1;
    }
}
