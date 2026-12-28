package io.github.muzachio.moneytrail.imports.internal;

import static io.github.muzachio.moneytrail.imports.internal.DecimalSeparator.COMMA;
import static io.github.muzachio.moneytrail.imports.internal.DecimalSeparator.POINT;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class DecimalSeparatorTests {

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '"',
            value = {
                "COMMA | 1.874,99 | 187499",
                "COMMA | 1874,99 | 187499",
                "COMMA | 1 874,99 | 187499",
                "COMMA | 1'874,99 | 187499",
                "COMMA | -12,5 | -1250",
                "COMMA | 12,50- | -1250",
                "COMMA | +12,50 | 1250",
                "COMMA | 1.234 | 123400",
                "COMMA | -12,50 € | -1250",
                "COMMA | 12,50 EUR | 1250",
                "COMMA | 0,05 | 5",
                "POINT | 1,234,567.89 | 123456789",
                "POINT | -€23.15 | -2315",
                "POINT | €-23.15 | -2315",
                "POINT | 1,234 | 123400",
                "POINT | 650 | 65000"
            })
    void readsCents(DecimalSeparator separator, String cell, long minor) {
        assertThat(separator.read(cell)).hasValue(minor);
    }

    /** What spreadsheets and banks put in amounts: no-break spaces, the real minus sign, the curly apostrophe. */
    @Test
    void readsTheOtherSpacesMinusSignAndApostrophe() {
        String noBreakSpace = String.valueOf((char) 0x00A0);
        String narrowNoBreakSpace = String.valueOf((char) 0x202F);
        String minusSign = String.valueOf((char) 0x2212);
        String apostrophe = String.valueOf((char) 0x2019);

        assertThat(COMMA.read(minusSign + "1" + noBreakSpace + "874,99")).hasValue(-187499);
        assertThat(COMMA.read("1" + narrowNoBreakSpace + "874,99" + noBreakSpace + "€"))
                .hasValue(187499);
        assertThat(POINT.read("1" + apostrophe + "874.99")).hasValue(187499);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "-",
                "abc",
                "12,505",
                "1.23",
                "12.50",
                "1.23,45",
                "12.3456,00",
                "1.234 567,00",
                "--5",
                "-5-",
                "1,2,3",
                "12,50 USD",
                "12345678901234,00"
            })
    void refusesWhatIsNotAnAmountInCents(String cell) {
        assertThat(COMMA.read(cell)).isEmpty();
    }

    @Test
    void guessesTheOneThatReadsTheMostAmounts() {
        assertThat(DecimalSeparator.guess(List.of("1.234", "0,50"), POINT)).isEqualTo(COMMA);
        assertThat(DecimalSeparator.guess(List.of("1,234", "0.50"), COMMA)).isEqualTo(POINT);
    }

    @Test
    void takesTheGivenOneWhenTheAmountsDoNotTell() {
        assertThat(DecimalSeparator.guess(List.of("12", "650"), POINT)).isEqualTo(POINT);
        assertThat(DecimalSeparator.guess(List.of("12", "650"), COMMA)).isEqualTo(COMMA);
    }
}
