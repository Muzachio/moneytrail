package io.github.muzachio.moneytrail.imports.internal;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.LongRange;

class DecimalSeparatorProperties {

    /** However an amount is written, the same cents come back: nothing is lost on the way to a long. */
    @Property
    void readsBackEveryAmountItsOwnWay(
            @ForAll @LongRange(min = -999_999_999_999_999L, max = 999_999_999_999_999L) long minor,
            @ForAll DecimalSeparator separator,
            @ForAll boolean grouped) {
        char decimal = separator == DecimalSeparator.COMMA ? ',' : '.';
        char thousands = separator == DecimalSeparator.COMMA ? '.' : ',';
        long absolute = Math.abs(minor);
        String units = Long.toString(absolute / 100);
        if (grouped) {
            units = units.replaceAll("(?<=\\d)(?=(\\d{3})+$)", String.valueOf(thousands));
        }
        long cents = absolute % 100;
        String written = (minor < 0 ? "-" : "") + units + decimal + (cents < 10 ? "0" : "") + cents;

        assertThat(separator.read(written)).as(written).hasValue(minor);
    }
}
