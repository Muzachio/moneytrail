package io.github.muzachio.moneytrail.recurring.internal;

import io.github.muzachio.moneytrail.personal.TransactionType;
import io.github.muzachio.moneytrail.shared.Money;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The {@code recurring_rules} and {@code recurring_occurrences} tables (V27), which only this module uses. */
@Repository
class RuleStore {

    private static final String COLUMNS = """
            id, user_id, type, amount_minor, currency, account_id, category_id, to_account_id, description,
            frequency, starts_on, ends_on, next_on, paused_at, paused_reason, version, created_at""";

    private final JdbcClient jdbc;

    RuleStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** A new rule, whose first occurrence to record is on its first day. */
    Rule insert(UUID userId, RepeatedTransaction transaction, Schedule schedule) {
        return jdbc.sql("""
                        INSERT INTO recurring_rules (user_id, type, amount_minor, currency, account_id, category_id,
                                                     to_account_id, description, frequency, starts_on, ends_on,
                                                     next_on)
                        VALUES (:userId, :type, :amountMinor, :currency, :accountId, :categoryId, :toAccountId,
                                :description, :frequency, :startsOn, :endsOn, :startsOn)
                        RETURNING\s""" + COLUMNS)
                .param("userId", userId)
                .params(transactionColumns(transaction))
                .param("frequency", schedule.frequency().name())
                .param("startsOn", schedule.startsOn())
                .param("endsOn", schedule.endsOn())
                .query(RuleStore::rule)
                .single();
    }

    /** Only the user's own: another user's rule is not found, as one that does not exist. */
    Optional<Rule> find(UUID userId, UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM recurring_rules WHERE id = :id AND user_id = :userId")
                .param("id", id)
                .param("userId", userId)
                .query(RuleStore::rule)
                .optional();
    }

    /**
     * The user's rule, locked until the transaction ends, so that a request and the daily job never
     * record the same rule at once: the second waits, then reads where the first left it.
     */
    Optional<Rule> lock(UUID userId, UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM recurring_rules WHERE id = :id AND user_id = :userId FOR UPDATE")
                .param("id", id)
                .param("userId", userId)
                .query(RuleStore::rule)
                .optional();
    }

    /** As {@link #lock(UUID, UUID)}, for the daily job, which records the rules of every user. */
    Optional<Rule> lock(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM recurring_rules WHERE id = :id FOR UPDATE")
                .param("id", id)
                .query(RuleStore::rule)
                .optional();
    }

    List<Rule> of(UUID userId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM recurring_rules WHERE user_id = :userId ORDER BY created_at, id")
                .param("userId", userId)
                .query(RuleStore::rule)
                .list();
    }

    /** The rules that are not paused and have an occurrence due by {@code today}, within their end. */
    List<UUID> dueBy(LocalDate today) {
        return jdbc.sql("""
                        SELECT id FROM recurring_rules
                        WHERE paused_at IS NULL AND next_on <= :today AND (ends_on IS NULL OR next_on <= ends_on)
                        ORDER BY next_on, id""")
                .param("today", today)
                .query((row, rowNumber) -> row.getObject("id", UUID.class))
                .list();
    }

    /**
     * Writes the rule as it is now. The caller holds its lock, so nobody changed it meanwhile; the
     * version is checked all the same, and {@code single()} fails loudly if it ever was.
     */
    Rule save(Rule rule) {
        Rule.Pause pause = rule.pause();
        return jdbc.sql("""
                        UPDATE recurring_rules
                        SET amount_minor = :amountMinor, currency = :currency, account_id = :accountId,
                            category_id = :categoryId, to_account_id = :toAccountId, description = :description,
                            ends_on = :endsOn, next_on = :nextOn, paused_at = :pausedAt, paused_reason = :pausedReason,
                            version = version + 1
                        WHERE id = :id AND version = :version
                        RETURNING\s""" + COLUMNS)
                .params(transactionColumns(rule.transaction()))
                .param("endsOn", rule.schedule().endsOn())
                .param("nextOn", rule.nextOn())
                .param("pausedAt", pause == null ? null : pause.at().atOffset(ZoneOffset.UTC))
                .param("pausedReason", pause == null ? null : pause.reason())
                .param("id", rule.id())
                .param("version", rule.version())
                .query(RuleStore::rule)
                .single();
    }

    /**
     * Pauses the rule with personal's refusal code, unless it changed since the daily job saw it
     * refused: the person may have chosen another account meanwhile, or paused it themselves.
     *
     * @return whether it was paused
     */
    boolean pauseUnchanged(UUID id, int version, String reason) {
        int paused = jdbc.sql("""
                        UPDATE recurring_rules
                        SET paused_at = now(), paused_reason = :reason, version = version + 1
                        WHERE id = :id AND version = :version AND paused_at IS NULL""")
                .param("reason", reason)
                .param("id", id)
                .param("version", version)
                .update();
        return paused == 1;
    }

    /** In the transaction that records the entry: the primary key refuses a day recorded already. */
    void saveOccurrence(UUID ruleId, LocalDate day, UUID entryId) {
        jdbc.sql("INSERT INTO recurring_occurrences (rule_id, occurs_on, entry_id) VALUES (:ruleId, :day, :entryId)")
                .param("ruleId", ruleId)
                .param("day", day)
                .param("entryId", entryId)
                .update();
    }

    /** A transfer keeps the account it leaves in {@code account_id} and the other in {@code to_account_id}. */
    private static Map<String, @Nullable Object> transactionColumns(RepeatedTransaction transaction) {
        Map<String, @Nullable Object> columns = new HashMap<>();
        columns.put("type", transaction.type().name());
        columns.put("amountMinor", transaction.amount().minor());
        columns.put("currency", transaction.amount().currency().getCurrencyCode());
        columns.put("description", transaction.description());
        switch (transaction) {
            case RepeatedTransaction.Expense expense -> {
                columns.put("accountId", expense.accountId());
                columns.put("categoryId", expense.categoryId());
                columns.put("toAccountId", null);
            }
            case RepeatedTransaction.Income income -> {
                columns.put("accountId", income.accountId());
                columns.put("categoryId", income.categoryId());
                columns.put("toAccountId", null);
            }
            case RepeatedTransaction.Transfer transfer -> {
                columns.put("accountId", transfer.fromAccountId());
                columns.put("categoryId", null);
                columns.put("toAccountId", transfer.toAccountId());
            }
        }
        return columns;
    }

    private static Rule rule(ResultSet row, int rowNumber) throws SQLException {
        Money amount = new Money(row.getLong("amount_minor"), Currency.getInstance(row.getString("currency")));
        UUID accountId = row.getObject("account_id", UUID.class);
        UUID categoryId = row.getObject("category_id", UUID.class);
        UUID toAccountId = row.getObject("to_account_id", UUID.class);
        String description = row.getString("description");
        RepeatedTransaction transaction = switch (TransactionType.valueOf(row.getString("type"))) {
            case EXPENSE -> new RepeatedTransaction.Expense(categoryId, accountId, amount, description);
            case INCOME -> new RepeatedTransaction.Income(categoryId, accountId, amount, description);
            case TRANSFER -> new RepeatedTransaction.Transfer(accountId, toAccountId, amount, description);
        };
        Schedule schedule = new Schedule(
                Frequency.valueOf(row.getString("frequency")),
                row.getObject("starts_on", LocalDate.class),
                row.getObject("ends_on", LocalDate.class));
        OffsetDateTime pausedAt = row.getObject("paused_at", OffsetDateTime.class);
        return new Rule(
                row.getObject("id", UUID.class),
                row.getObject("user_id", UUID.class),
                transaction,
                schedule,
                row.getObject("next_on", LocalDate.class),
                pausedAt == null ? null : new Rule.Pause(pausedAt.toInstant(), row.getString("paused_reason")),
                row.getInt("version"),
                row.getObject("created_at", OffsetDateTime.class).toInstant());
    }
}
