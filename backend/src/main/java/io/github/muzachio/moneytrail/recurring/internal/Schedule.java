package io.github.muzachio.moneytrail.recurring.internal;

import static java.time.temporal.ChronoUnit.DAYS;
import static java.time.temporal.ChronoUnit.MONTHS;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The days a rule's occurrences fall on (ADR-0018), Europe/Lisbon days like the rest of the API. The
 * {@code k}-th is {@code k} weeks, months or years after {@code startsOn}, counted from it and not
 * from the one before: a rule on the 31st falls on the 30th of a shorter month and on the 31st again
 * after it, and one on 29 February on the 28th in the years that have none.
 *
 * @param endsOn the last day an occurrence may fall on, if the rule has an end
 */
record Schedule(
        Frequency frequency, LocalDate startsOn, @Nullable LocalDate endsOn) {

    Schedule {
        if (endsOn != null && endsOn.isBefore(startsOn)) {
            throw RecurringRuleException.endsBeforeItStarts(endsOn, startsOn);
        }
    }

    Schedule endingOn(@Nullable LocalDate day) {
        return new Schedule(frequency, startsOn, day);
    }

    /** The occurrence number {@code k}, the first being 0, whether or not it is past the end. */
    LocalDate occurrence(long k) {
        return switch (frequency) {
            case WEEKLY -> startsOn.plusWeeks(k);
            case MONTHLY -> startsOn.plusMonths(k);
            case YEARLY -> startsOn.plusYears(k);
        };
    }

    /**
     * The first occurrence on or after {@code day}, whether or not it is past the end. Each month or
     * year has exactly one occurrence from the start on, so the one of {@code day}'s month or year is
     * it, unless it fell before {@code day}: then it is the next month's or year's.
     */
    LocalDate firstOnOrAfter(LocalDate day) {
        if (!day.isAfter(startsOn)) {
            return startsOn;
        }
        long k = switch (frequency) {
            case WEEKLY -> Math.ceilDiv(DAYS.between(startsOn, day), 7);
            case MONTHLY -> MONTHS.between(YearMonth.from(startsOn), YearMonth.from(day));
            case YEARLY -> (long) day.getYear() - startsOn.getYear();
        };
        LocalDate candidate = occurrence(k);
        return candidate.isBefore(day) ? occurrence(k + 1) : candidate;
    }

    /** The occurrence that follows the one on {@code day}. */
    LocalDate after(LocalDate day) {
        return firstOnOrAfter(day.plusDays(1));
    }

    /** Whether an occurrence on {@code day} is within the end, if the rule has one. */
    boolean includes(LocalDate day) {
        return endsOn == null || !day.isAfter(endsOn);
    }

    /** The occurrences from {@code from} to {@code to}, both included, within the end. */
    List<LocalDate> between(LocalDate from, LocalDate to) {
        List<LocalDate> days = new ArrayList<>();
        for (LocalDate day = firstOnOrAfter(from); !day.isAfter(to) && includes(day); day = after(day)) {
            days.add(day);
        }
        return days;
    }

    /**
     * What a rule whose next occurrence is on {@code nextOn} records by {@code today}: the days due,
     * oldest first, and the day of the occurrence after them, its next one once they are recorded.
     */
    Due due(LocalDate nextOn, LocalDate today) {
        List<LocalDate> days = between(nextOn, today);
        return new Due(days, days.isEmpty() ? nextOn : after(days.getLast()));
    }

    record Due(List<LocalDate> days, LocalDate nextOn) {}
}
