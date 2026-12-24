package io.github.muzachio.moneytrail.recurring.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.muzachio.moneytrail.shared.DomainException;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The days of api/openapi.yaml's RecurringFrequency, by example. */
class ScheduleTests {

    @Test
    void aMonthlyRuleOnThe31stFallsOnTheLastDayOfAShorterMonth() {
        Schedule schedule = new Schedule(Frequency.MONTHLY, LocalDate.of(2027, 1, 31), null);

        assertThat(schedule.between(LocalDate.of(2027, 1, 1), LocalDate.of(2027, 6, 30)))
                .containsExactly(
                        LocalDate.of(2027, 1, 31),
                        LocalDate.of(2027, 2, 28),
                        LocalDate.of(2027, 3, 31),
                        LocalDate.of(2027, 4, 30),
                        LocalDate.of(2027, 5, 31),
                        LocalDate.of(2027, 6, 30));
        assertThat(new Schedule(Frequency.MONTHLY, LocalDate.of(2028, 1, 31), null).after(LocalDate.of(2028, 1, 31)))
                .as("in a leap year")
                .isEqualTo(LocalDate.of(2028, 2, 29));
    }

    @Test
    void aYearlyRuleOn29FebruaryFallsOnThe28thInOtherYears() {
        Schedule schedule = new Schedule(Frequency.YEARLY, LocalDate.of(2028, 2, 29), null);

        assertThat(schedule.between(LocalDate.of(2028, 1, 1), LocalDate.of(2032, 12, 31)))
                .containsExactly(
                        LocalDate.of(2028, 2, 29),
                        LocalDate.of(2029, 2, 28),
                        LocalDate.of(2030, 2, 28),
                        LocalDate.of(2031, 2, 28),
                        LocalDate.of(2032, 2, 29));
    }

    @Test
    void aWeeklyRuleFallsOnTheDayOfTheWeekItStarts() {
        Schedule schedule = new Schedule(Frequency.WEEKLY, LocalDate.of(2026, 12, 24), null);

        assertThat(schedule.firstOnOrAfter(LocalDate.of(2026, 12, 25))).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(schedule.firstOnOrAfter(LocalDate.of(2026, 12, 31))).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(schedule.firstOnOrAfter(LocalDate.of(2026, 1, 1)))
                .as("before the start")
                .isEqualTo(LocalDate.of(2026, 12, 24));
    }

    @Test
    void theEndIsItsLastDay() {
        Schedule schedule = new Schedule(Frequency.MONTHLY, LocalDate.of(2026, 10, 8), LocalDate.of(2026, 12, 8));

        assertThat(schedule.between(LocalDate.of(2026, 1, 1), LocalDate.of(2027, 12, 31)))
                .containsExactly(LocalDate.of(2026, 10, 8), LocalDate.of(2026, 11, 8), LocalDate.of(2026, 12, 8));
        assertThat(schedule.includes(LocalDate.of(2026, 12, 8))).isTrue();
        assertThat(schedule.includes(LocalDate.of(2026, 12, 9))).isFalse();
    }

    @Test
    void whatIsDueStartsAtTheNextDayAndMovesItPastWhatItRecords() {
        Schedule schedule = new Schedule(Frequency.WEEKLY, LocalDate.of(2026, 12, 3), null);

        Schedule.Due due = schedule.due(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 24));

        assertThat(due.days())
                .containsExactly(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 17), LocalDate.of(2026, 12, 24));
        assertThat(due.nextOn()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(schedule.due(LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 24)))
                .isEqualTo(new Schedule.Due(List.of(), LocalDate.of(2026, 12, 31)));
    }

    @Test
    void aRuleCannotEndBeforeItStarts() {
        assertThatThrownBy(() -> new Schedule(Frequency.WEEKLY, LocalDate.of(2026, 12, 24), LocalDate.of(2026, 12, 23)))
                .isInstanceOfSatisfying(
                        DomainException.class, e -> assertThat(e.code()).isEqualTo("invalid_period"));
    }
}
