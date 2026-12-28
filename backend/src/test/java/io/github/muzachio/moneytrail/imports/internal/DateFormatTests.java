package io.github.muzachio.moneytrail.imports.internal;

import static io.github.muzachio.moneytrail.imports.internal.DateFormat.DAY_MONTH_YEAR;
import static io.github.muzachio.moneytrail.imports.internal.DateFormat.MONTH_DAY_YEAR;
import static io.github.muzachio.moneytrail.imports.internal.DateFormat.YEAR_MONTH_DAY;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class DateFormatTests {

    private static final LocalDate DAY = LocalDate.of(2026, 11, 5);

    @ParameterizedTest
    @CsvSource({
        "DAY_MONTH_YEAR, 05-11-2026",
        "DAY_MONTH_YEAR, 5/11/2026",
        "DAY_MONTH_YEAR, 05.11.26",
        "DAY_MONTH_YEAR, 05-11-2026 14:03",
        "MONTH_DAY_YEAR, 11/05/2026",
        "YEAR_MONTH_DAY, 2026-11-05",
        "YEAR_MONTH_DAY, 2026/11/5",
        "YEAR_MONTH_DAY, 20261105",
        "YEAR_MONTH_DAY, 2026-11-05T14:03:22Z",
        "YEAR_MONTH_DAY, ' 2026-11-05 '"
    })
    void readsADay(DateFormat format, String cell) {
        assertThat(format.read(cell)).contains(DAY);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"", "31-02-2026", "05-13-2026", "05-11/2026", "2026-11-05", "05-11", "5 Nov 2026", "05-11-1026"})
    void refusesWhatIsNotADayInItsOrder(String cell) {
        assertThat(DAY_MONTH_YEAR.read(cell)).isEmpty();
    }

    @Test
    void doesNotTakeAShorterNumberForADateWithNothingBetweenItsParts() {
        assertThat(YEAR_MONTH_DAY.read("202611")).isEmpty();
        assertThat(YEAR_MONTH_DAY.read("2026115")).isEmpty();
        assertThat(DateFormat.looksLikeOne("12345678")).isFalse();
    }

    @Test
    void guessesTheFormatThatReadsTheMostDates() {
        assertThat(DateFormat.guess(List.of("01-11-2026", "25-11-2026"))).isEqualTo(DAY_MONTH_YEAR);
        assertThat(DateFormat.guess(List.of("11/01/2026", "11/25/2026"))).isEqualTo(MONTH_DAY_YEAR);
        assertThat(DateFormat.guess(List.of("2026-11-01", "total"))).isEqualTo(YEAR_MONTH_DAY);
    }

    @Test
    void putsTheDayFirstWhenTheDatesDoNotTell() {
        assertThat(DateFormat.guess(List.of("01-11-2026", "02-11-2026"))).isEqualTo(DAY_MONTH_YEAR);
        assertThat(DateFormat.guess(List.of())).isEqualTo(DAY_MONTH_YEAR);
    }
}
