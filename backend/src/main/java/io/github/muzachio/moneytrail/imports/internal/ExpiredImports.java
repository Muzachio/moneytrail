package io.github.muzachio.moneytrail.imports.internal;

import java.time.Duration;
import net.javacrumbs.shedlock.core.LockAssert;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes the imports nobody finished, files included, once they are 7 days old (ADR-0021), in a
 * process that runs the scheduled jobs (shared.scheduling). A recorded one has no file any more, only
 * its report, and stays.
 */
@Component
@ConditionalOnBooleanProperty("moneytrail.jobs.enabled")
class ExpiredImports {

    static final Duration KEPT_FOR = Duration.ofDays(7);

    private static final Logger log = LoggerFactory.getLogger(ExpiredImports.class);

    private final ImportStore imports;

    ExpiredImports(ImportStore imports) {
        this.imports = imports;
    }

    /**
     * Every day at 03:00 UTC, in one process only. ShedLock wraps the method in a proxy, so it must be
     * public; the lock is held for at least 5 minutes, so a process whose clock runs a little late
     * finds it taken instead of deleting a second time.
     */
    // 03:00 sharp, the minute of the other daily jobs: Spring Session's hourly cleanup
    // (application-prod.yml) wakes Neon's free compute then anyway, so this job adds no wake-up of
    // its own (ADR-0018).
    @Scheduled(cron = "0 0 3 * * *", zone = "UTC")
    @SchedulerLock(name = "delete-expired-imports", lockAtLeastFor = "PT5M")
    public void delete() {
        // Fails loudly if the method ever runs without ShedLock's proxy.
        LockAssert.assertLocked();
        int deleted = imports.deleteUnrecordedOlderThan(KEPT_FOR);
        log.info("Deleted {} unfinished imports older than {}", deleted, KEPT_FOR);
    }
}
