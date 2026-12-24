package io.github.muzachio.moneytrail.recurring.internal;

import java.time.LocalDate;
import net.javacrumbs.shedlock.core.LockAssert;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Records the recurring rules' occurrences on their day (ADR-0018), once a day, in a process that
 * runs the scheduled jobs (shared.scheduling). Each run records every occurrence due by today in
 * Europe/Lisbon, so the days missed while the app was down are caught up by the next run.
 */
@Component
@ConditionalOnBooleanProperty("moneytrail.jobs.enabled")
class DueOccurrencesJob {

    private static final Logger log = LoggerFactory.getLogger(DueOccurrencesJob.class);

    private final DueOccurrences occurrences;

    DueOccurrencesJob(DueOccurrences occurrences) {
        this.occurrences = occurrences;
    }

    /**
     * Every day at 03:00 UTC, 03:00 or 04:00 in Lisbon, so it records the day that has just begun.
     * ShedLock keeps a run to one process: it wraps the method in a proxy, so the method must be
     * public, and holds the lock for at least 5 minutes, so a process whose clock runs a little late
     * finds it taken instead of running a second time. A second run would record nothing twice anyway.
     */
    // 03:00 sharp, the minute of the idempotency-key cleanup: Neon's free compute stops after a few
    // idle minutes, and Spring Session's hourly cleanup (application-prod.yml) wakes it at the top of
    // every hour anyway, so this job adds no wake-up of its own (ADR-0018).
    @Scheduled(cron = "0 0 3 * * *", zone = "UTC")
    @SchedulerLock(name = "record-recurring-occurrences", lockAtLeastFor = "PT5M")
    public void record() {
        // Fails loudly if the method ever runs without ShedLock's proxy.
        LockAssert.assertLocked();
        LocalDate today = RecurringRules.today();
        DueOccurrences.Run run = occurrences.recordDueBy(today);
        log.info(
                "Recorded the occurrences due by {} of {} recurring rules; paused {}, failed {}",
                today,
                run.recorded(),
                run.paused(),
                run.failed());
    }
}
