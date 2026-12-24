package io.github.muzachio.moneytrail.recurring.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.muzachio.moneytrail.WorkerIntegrationTest;
import io.github.muzachio.moneytrail.identity.UserSignedIn;
import io.github.muzachio.moneytrail.ledger.Account;
import io.github.muzachio.moneytrail.ledger.AccountKind;
import io.github.muzachio.moneytrail.ledger.LedgerOwner;
import io.github.muzachio.moneytrail.ledger.LedgerService;
import io.github.muzachio.moneytrail.ledger.NewAccount;
import io.github.muzachio.moneytrail.shared.Money;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.scheduling.support.SimpleTriggerContext;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The daily job in the worker process: when it runs, and ShedLock keeping it to one run at a time
 * whichever processes have the scheduled jobs on. What it records is in {@link DueOccurrencesTests}.
 */
class DueOccurrencesJobTests extends WorkerIntegrationTest {

    private static final String LOCK = "record-recurring-occurrences";
    private static final Currency EUR = Currency.getInstance("EUR");

    @Autowired
    private DueOccurrencesJob job;

    @Autowired
    private RecurringRules rules;

    @Autowired
    private ScheduledTaskHolder scheduledTasks;

    @Autowired
    private LedgerService ledger;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcClient jdbc;

    private LocalDate today;
    private UUID rule;

    /** A rule of Ana's whose first occurrence is today and not recorded yet, as at midnight in Lisbon. */
    @BeforeEach
    void aRuleDueTodayAndTheLockReleased() {
        today = RecurringRules.today();
        UUID ana = signedInUser();
        UUID ledgerId = ledger.findLedger(LedgerOwner.user(ana)).orElseThrow().id();
        UUID checking = ledger.openAccount(new NewAccount(ledgerId, AccountKind.ASSET, "checking", "Checking", EUR))
                .id();
        UUID food = ledger.accounts(ledgerId).stream()
                .filter(account -> "food".equals(account.subtype()))
                .map(Account::id)
                .findFirst()
                .orElseThrow();
        rule = rules.create(
                        ana,
                        new RepeatedTransaction.Expense(food, checking, new Money(1000, EUR), "Veg box"),
                        new Schedule(Frequency.WEEKLY, today.plusWeeks(1), null))
                .id();
        jdbc.sql("UPDATE recurring_rules SET starts_on = :today, next_on = :today WHERE id = :id")
                .param("today", today)
                .param("id", rule)
                .update();
        // A run holds the lock for at least 5 minutes, so each test starts from a released one.
        lockUntil("- interval '1 second'", "a-finished-run");
    }

    @Test
    void runsEveryDayAt3Utc() {
        assertThat(scheduledJob().getExpression()).isEqualTo("0 0 3 * * *");
    }

    /**
     * Production deletes expired sessions at the top of every hour (application-prod.yml), which wakes
     * Neon's free compute anyway; the job runs in one of those minutes, the idempotency-key cleanup's,
     * so it never wakes it on its own.
     */
    @Test
    void runsInAMinuteOfTheHourlySessionCleanup() throws IOException {
        Clock middayUtc = Clock.fixed(Instant.parse("2026-12-24T12:00:00Z"), ZoneOffset.UTC);
        Instant nextRun =
                Objects.requireNonNull(scheduledJob().getTrigger().nextExecution(new SimpleTriggerContext(middayUtc)));
        assertThat(nextRun).isEqualTo(Instant.parse("2026-12-25T03:00:00Z"));

        Object cron = new YamlPropertySourceLoader()
                .load("application-prod.yml", new ClassPathResource("application-prod.yml"))
                .getFirst()
                .getProperty("spring.session.jdbc.cleanup-cron");
        CronExpression sessionCleanup = CronExpression.parse(String.valueOf(cron));
        assertThat(sessionCleanup.next(nextRun.minusSeconds(1).atZone(ZoneOffset.UTC)))
                .isEqualTo(nextRun.atZone(ZoneOffset.UTC));
    }

    @Test
    void recordsTheOccurrencesDueTodayAndASecondRunRecordsNothingTwice() {
        job.record();
        assertThat(occurrencesOf(rule)).containsExactly(today);

        lockUntil("- interval '1 second'", "a-finished-run");
        job.record();
        assertThat(occurrencesOf(rule)).containsExactly(today);
        assertThat(entriesRecordedBy(rule)).isEqualTo(1);
    }

    /** An api and a worker with the jobs on at the same time: only one of them records. */
    @Test
    void skipsTheRunWhileAnotherProcessHoldsTheLock() {
        lockUntil("+ interval '10 minutes'", "another-process");

        job.record();
        assertThat(occurrencesOf(rule)).isEmpty();

        lockUntil("- interval '1 second'", "another-process");
        job.record();
        assertThat(occurrencesOf(rule)).containsExactly(today);
    }

    private CronTask scheduledJob() {
        List<CronTask> found = scheduledTasks.getScheduledTasks().stream()
                .map(ScheduledTask::getTask)
                .filter(task -> task.toString().endsWith("DueOccurrencesJob.record"))
                .filter(CronTask.class::isInstance)
                .map(CronTask.class::cast)
                .toList();
        assertThat(found).hasSize(1);
        return found.getFirst();
    }

    private List<LocalDate> occurrencesOf(UUID ruleId) {
        return jdbc.sql("SELECT occurs_on FROM recurring_occurrences WHERE rule_id = :rule ORDER BY occurs_on")
                .param("rule", ruleId)
                .query((row, rowNumber) -> row.getObject("occurs_on", LocalDate.class))
                .list();
    }

    private long entriesRecordedBy(UUID ruleId) {
        return jdbc.sql("SELECT count(*) FROM transaction_origins WHERE kind = 'RECURRING_RULE' AND source_id = :rule")
                .param("rule", ruleId)
                .query(Long.class)
                .single();
    }

    /**
     * Sets the job's row as another process leaves it. ShedLock keeps the row once it exists and only
     * moves {@code lock_until}, and it remembers that the row exists, so a test must not delete it.
     */
    private void lockUntil(String fromNow, String lockedBy) {
        jdbc.sql("""
                        INSERT INTO shedlock (name, lock_until, locked_at, locked_by)
                        VALUES (:name, timezone('utc', now()) %s, timezone('utc', now()), :lockedBy)
                        ON CONFLICT (name) DO UPDATE
                        SET lock_until = excluded.lock_until, locked_at = excluded.locked_at,
                            locked_by = excluded.locked_by""".formatted(fromNow))
                .param("name", LOCK)
                .param("lockedBy", lockedBy)
                .update();
    }

    private UUID signedInUser() {
        UUID userId = jdbc.sql("INSERT INTO users (email, name) VALUES (:email, 'Recurring Worker Test') RETURNING id")
                .param("email", "recurring-worker-" + UUID.randomUUID() + "@example.com")
                .query(UUID.class)
                .single();
        transactions.executeWithoutResult(status -> events.publishEvent(new UserSignedIn(userId)));
        return userId;
    }
}
