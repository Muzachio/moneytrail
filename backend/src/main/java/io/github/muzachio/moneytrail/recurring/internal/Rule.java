package io.github.muzachio.moneytrail.recurring.internal;

import io.github.muzachio.moneytrail.personal.TransactionOrigin;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A recurring rule as stored (V27): what it records, when, and the day of its next occurrence, which
 * only moves forward.
 *
 * @param nextOn the day of the next occurrence to record; past the schedule's end, the rule has ended
 * @param pause when and why the rule was paused, if it is
 * @param version moves on every change of the row (see {@link RuleStore#pauseUnchanged})
 */
record Rule(
        UUID id,
        UUID userId,
        RepeatedTransaction transaction,
        Schedule schedule,
        LocalDate nextOn,
        @Nullable Pause pause,
        int version,
        Instant createdAt) {

    /** @param reason null when the user paused the rule; personal's refusal code when the app did */
    record Pause(Instant at, @Nullable String reason) {}

    enum Status {
        ACTIVE,
        PAUSED,
        ENDED
    }

    Status status() {
        if (pause != null) {
            return Status.PAUSED;
        }
        return schedule.includes(nextOn) ? Status.ACTIVE : Status.ENDED;
    }

    /** Whether it records its occurrences on their day: neither paused nor ended. */
    boolean records() {
        return status() == Status.ACTIVE;
    }

    TransactionOrigin origin() {
        return new TransactionOrigin(TransactionOrigin.Kind.RECURRING_RULE, id);
    }

    Rule withNextOn(LocalDate day) {
        return new Rule(id, userId, transaction, schedule, day, pause, version, createdAt);
    }

    /**
     * The rule after {@code change}, on {@code today}. A change applies to the occurrences not
     * recorded yet, which start at {@link #nextOn}, so the past stays as it is: an end before today
     * is refused. A rule that starts recording again after it was paused or had ended skips the days
     * it did not record on: they are not recorded at once, which would surprise the person with a
     * burst of transactions (ADR-0018).
     */
    Rule with(RuleChange change, LocalDate today, Instant now) {
        if (change.isEmpty()) {
            throw RecurringRuleException.badRequest("Send at least one property to change.");
        }
        Schedule changedSchedule = schedule;
        LocalDate endsOn = change.endsOn();
        if (endsOn != null) {
            if (endsOn.isBefore(today)) {
                throw RecurringRuleException.endsBeforeToday(endsOn, today);
            }
            changedSchedule = schedule.endingOn(endsOn);
        } else if (change.noEnd()) {
            changedSchedule = schedule.endingOn(null);
        }
        Boolean paused = change.paused();
        Pause changedPause = pause;
        if (Boolean.TRUE.equals(paused) && pause == null) {
            changedPause = new Pause(now, null);
        } else if (Boolean.FALSE.equals(paused)) {
            changedPause = null;
        }
        LocalDate changedNextOn = nextOn;
        if (!records() && changedPause == null) {
            LocalDate fromToday = changedSchedule.firstOnOrAfter(today);
            changedNextOn = fromToday.isAfter(nextOn) ? fromToday : nextOn;
        }
        return new Rule(
                id, userId, transaction.with(change), changedSchedule, changedNextOn, changedPause, version, createdAt);
    }
}
