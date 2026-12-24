package io.github.muzachio.moneytrail.recurring.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Month;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;
import org.jspecify.annotations.Nullable;

/**
 * The days of a rule's occurrences (ADR-0018), for any first day and any frequency: they always move
 * forward, a monthly rule falls once in every month whatever its day, and recording what is due as
 * the daily job does, twice a run, records each day once and none twice.
 */
class ScheduleProperties {

    /** Days are counted from here, so that every day of the month and leap years come up. */
    private static final LocalDate EPOCH = LocalDate.of(2000, 1, 1);

    @Property
    void occurrencesAlwaysMoveForward(
            @ForAll Frequency frequency,
            @ForAll @IntRange(max = 40_000) int start,
            @ForAll @IntRange(max = 600) int k) {
        Schedule schedule = new Schedule(frequency, EPOCH.plusDays(start), null);
        LocalDate occurrence = schedule.occurrence(k);
        LocalDate next = schedule.occurrence(k + 1L);

        assertThat(next).isAfter(occurrence);
        assertThat(schedule.firstOnOrAfter(occurrence)).isEqualTo(occurrence);
        assertThat(schedule.after(occurrence))
                .as("nothing falls between two occurrences")
                .isEqualTo(next);
    }

    @Property
    void theFirstOccurrenceOnOrAfterADayIsNeverBeforeIt(
            @ForAll Frequency frequency,
            @ForAll @IntRange(max = 40_000) int start,
            @ForAll @IntRange(min = -400, max = 4_000) int day) {
        LocalDate startsOn = EPOCH.plusDays(start);
        Schedule schedule = new Schedule(frequency, startsOn, null);
        LocalDate from = startsOn.plusDays(day);

        LocalDate first = schedule.firstOnOrAfter(from);

        assertThat(first).isAfterOrEqualTo(from).isAfterOrEqualTo(startsOn);
        assertThat(schedule.firstOnOrAfter(first)).as("it is an occurrence").isEqualTo(first);
    }

    /** The 29th to the 31st fall on the last day of a shorter month, and come back after it. */
    @Property
    void aMonthlyRuleRecordsExactlyOnePerMonthWhateverItsDay(
            @ForAll @IntRange(min = 2000, max = 2100) int year,
            @ForAll Month month,
            @ForAll @IntRange(min = 1, max = 31) int day,
            @ForAll @IntRange(max = 600) int monthsLater) {
        LocalDate startsOn = LocalDate.of(
                year, month, Math.min(day, YearMonth.of(year, month).lengthOfMonth()));
        Schedule schedule = new Schedule(Frequency.MONTHLY, startsOn, null);
        YearMonth later = YearMonth.from(startsOn).plusMonths(monthsLater);

        List<LocalDate> days = schedule.between(later.atDay(1), later.atEndOfMonth());

        assertThat(days)
                .singleElement()
                .isEqualTo(later.atDay(Math.min(startsOn.getDayOfMonth(), later.lengthOfMonth())));
    }

    /** 29 February falls on the 28th in the years that have none. */
    @Property
    void aYearlyRuleRecordsExactlyOnePerYear(
            @ForAll @IntRange(max = 40_000) int start, @ForAll @IntRange(max = 200) int yearsLater) {
        LocalDate startsOn = EPOCH.plusDays(start);
        Schedule schedule = new Schedule(Frequency.YEARLY, startsOn, null);
        int year = startsOn.getYear() + yearsLater;

        List<LocalDate> days = schedule.between(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31));

        YearMonth sameMonth = YearMonth.of(year, startsOn.getMonth());
        assertThat(days)
                .singleElement()
                .isEqualTo(sameMonth.atDay(Math.min(startsOn.getDayOfMonth(), sameMonth.lengthOfMonth())));
    }

    @Property
    void aWeeklyRuleRecordsOnTheSameDayOfEveryWeek(
            @ForAll @IntRange(max = 40_000) int start, @ForAll @IntRange(max = 3_000) int days) {
        LocalDate startsOn = EPOCH.plusDays(start);
        Schedule schedule = new Schedule(Frequency.WEEKLY, startsOn, null);

        List<LocalDate> occurrences = schedule.between(startsOn, startsOn.plusDays(days));

        DayOfWeek dayOfWeek = startsOn.getDayOfWeek();
        assertThat(occurrences)
                .hasSize(days / 7 + 1)
                .allSatisfy(occurrence -> assertThat(occurrence.getDayOfWeek()).isEqualTo(dayOfWeek));
    }

    /**
     * The daily job, run twice on each of its days, which come in order but with gaps (the app was
     * down): each run records what is due from the rule's next day, and moves the next day past it, as
     * {@link Occurrences#recordDue} does. Each day is recorded once, none twice, the second run of a
     * day records nothing, and in the end every occurrence up to the last run is recorded, within the
     * rule's end.
     */
    @Property
    void runningTheJobTwiceRecordsNothingTwice(
            @ForAll Frequency frequency,
            @ForAll @IntRange(max = 40_000) int start,
            @ForAll @IntRange(min = -1, max = 3_000) int end,
            @ForAll @Size(max = 12) List<@IntRange(min = -30, max = 3_000) Integer> runs) {
        LocalDate startsOn = EPOCH.plusDays(start);
        @Nullable LocalDate endsOn = end < 0 ? null : startsOn.plusDays(end);
        Schedule schedule = new Schedule(frequency, startsOn, endsOn);
        List<LocalDate> runDays = runs.stream().sorted().map(startsOn::plusDays).toList();

        LocalDate nextOn = startsOn;
        List<LocalDate> recorded = new ArrayList<>();
        for (LocalDate runDay : runDays) {
            Schedule.Due first = schedule.due(nextOn, runDay);
            recorded.addAll(first.days());
            Schedule.Due second = schedule.due(first.nextOn(), runDay);
            assertThat(second.days()).as("the second run of %s", runDay).isEmpty();
            assertThat(second.nextOn()).isEqualTo(first.nextOn());
            nextOn = second.nextOn();
        }

        assertThat(recorded).doesNotHaveDuplicates().isSorted();
        if (!runDays.isEmpty()) {
            assertThat(recorded).isEqualTo(schedule.between(startsOn, runDays.getLast()));
        }
        assertThat(recorded)
                .allSatisfy(day -> assertThat(schedule.includes(day)).isTrue());
    }
}
