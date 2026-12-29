package io.github.muzachio.moneytrail.imports.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.muzachio.moneytrail.WorkerIntegrationTest;
import io.github.muzachio.moneytrail.identity.UserSignedIn;
import io.github.muzachio.moneytrail.ledger.AccountKind;
import io.github.muzachio.moneytrail.ledger.LedgerOwner;
import io.github.muzachio.moneytrail.ledger.LedgerService;
import io.github.muzachio.moneytrail.ledger.NewAccount;
import java.nio.charset.StandardCharsets;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.transaction.support.TransactionTemplate;

/** The daily deletion of the files nobody finished importing, in the worker process. */
class ExpiredImportsTests extends WorkerIntegrationTest {

    private static final byte[] FILE =
            "Date;Description;Amount\n05-11-2026;Bakery;-1,20\n".getBytes(StandardCharsets.UTF_8);

    @Autowired
    private ExpiredImports job;

    @Autowired
    private Imports imports;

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

    private UUID ana;
    private UUID checking;

    @BeforeEach
    void anaWithAnAccountAndTheLockReleased() {
        ana = jdbc.sql("INSERT INTO users (email, name) VALUES (:email, 'Imports Worker Test') RETURNING id")
                .param("email", "imports-worker-" + UUID.randomUUID() + "@example.com")
                .query(UUID.class)
                .single();
        transactions.executeWithoutResult(status -> events.publishEvent(new UserSignedIn(ana)));
        UUID ledgerId = ledger.findLedger(LedgerOwner.user(ana)).orElseThrow().id();
        checking = ledger.openAccount(new NewAccount(
                        ledgerId, AccountKind.ASSET, "checking", "Checking", Currency.getInstance("EUR")))
                .id();
        lockUntil("- interval '1 second'");
    }

    /** With the other daily jobs, in a minute when Neon is awake anyway (ScheduledDatabaseWorkTests). */
    @Test
    void runsEveryDayAt3Utc() {
        assertThat(scheduledTasks.getScheduledTasks())
                .extracting(ScheduledTask::getTask)
                .filteredOn(task -> task.toString().endsWith("ExpiredImports.delete"))
                .singleElement()
                .isInstanceOfSatisfying(
                        CronTask.class, task -> assertThat(task.getExpression()).isEqualTo("0 0 3 * * *"));
    }

    @Test
    void deletesTheFilesOlderThan7DaysAndNoOther() {
        UUID expired = uploaded("7 days 1 minute");
        UUID recent = uploaded("6 days 23 hours");

        job.delete();

        assertThat(importsOf(ana)).containsExactly(recent).doesNotContain(expired);
    }

    /** Its file went when it was recorded; the report stays for good. */
    @Test
    void keepsTheReportOfARecordedImport() {
        UUID recorded = uploaded("30 days");
        jdbc.sql("""
                        UPDATE imports SET status = 'RECORDED', content = NULL, recorded = 1, imported_before = 0,
                                           left_out = 0, unreadable = 0
                        WHERE id = :id""").param("id", recorded).update();

        job.delete();

        assertThat(importsOf(ana)).containsExactly(recorded);
    }

    @Test
    void skipsTheRunWhileAnotherProcessHoldsTheLock() {
        UUID expired = uploaded("8 days");
        lockUntil("+ interval '10 minutes'");

        job.delete();

        assertThat(importsOf(ana)).containsExactly(expired);
    }

    private UUID uploaded(String ago) {
        UUID id = imports.create(ana, checking, FILE).stored().id();
        jdbc.sql("UPDATE imports SET created_at = now() - CAST(:ago AS interval) WHERE id = :id")
                .param("ago", ago)
                .param("id", id)
                .update();
        return id;
    }

    private List<UUID> importsOf(UUID userId) {
        return jdbc.sql("SELECT id FROM imports WHERE user_id = :user")
                .param("user", userId)
                .query((row, rowNumber) -> row.getObject("id", UUID.class))
                .list();
    }

    /** Sets the job's row as a run or another process leaves it; ShedLock remembers that it exists. */
    private void lockUntil(String fromNow) {
        jdbc.sql("""
                        INSERT INTO shedlock (name, lock_until, locked_at, locked_by)
                        VALUES ('delete-expired-imports', timezone('utc', now()) %s, timezone('utc', now()), 'test')
                        ON CONFLICT (name) DO UPDATE SET lock_until = excluded.lock_until""".formatted(fromNow)).update();
    }
}
