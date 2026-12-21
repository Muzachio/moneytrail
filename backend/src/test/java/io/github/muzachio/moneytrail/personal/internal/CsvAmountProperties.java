package io.github.muzachio.moneytrail.personal.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.muzachio.moneytrail.shared.Money;
import java.util.Currency;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.LongRange;

/**
 * Every amount the API takes is written with both decimals and reads back as the same minor units,
 * so a spreadsheet, or an import of the file (#147), sees exactly what the ledger holds.
 */
class CsvAmountProperties {

    private static final Currency EUR = Currency.getInstance("EUR");

    @Property
    void readsBackAsTheSameMinorUnits(
            @ForAll @LongRange(min = -9_007_199_254_740_991L, max = 9_007_199_254_740_991L) long minor,
            @ForAll CsvLanguage language) {
        String written = language.amount(new Money(minor, EUR));
        char decimalMark = language == CsvLanguage.ENGLISH ? '.' : ',';

        assertThat(written).matches("-?(0|[1-9][0-9]*)\\" + decimalMark + "[0-9]{2}");
        assertThat(Long.parseLong(written.replace(String.valueOf(decimalMark), "")))
                .isEqualTo(minor);
    }
}
