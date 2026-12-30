package io.github.muzachio.moneytrail.budgets.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.muzachio.moneytrail.shared.Money;
import java.math.BigInteger;
import java.util.Currency;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.LongRange;

/** The comparison of ADR-0020, {@code spent × 100 ≥ limit × percent}, for every limit the API takes. */
class ThresholdProperties {

    /** 2^53 − 1, the largest amount of the API. */
    private static final long LARGEST_LIMIT = 9007199254740991L;

    @Property
    void isReachedExactlyWhenSpentTimes100IsAtLeastLimitTimesPercent(
            @ForAll @LongRange(min = 1, max = LARGEST_LIMIT) long limit,
            @ForAll @LongRange(min = 0) long spent,
            @ForAll Threshold threshold) {
        BigInteger spentTimes100 = BigInteger.valueOf(spent).multiply(BigInteger.valueOf(100));
        BigInteger limitTimesPercent = BigInteger.valueOf(limit).multiply(BigInteger.valueOf(threshold.percent()));

        assertThat(threshold.isReached(eur(spent), eur(limit)))
                .isEqualTo(spentTimes100.compareTo(limitTimesPercent) >= 0);
    }

    /** Random amounts rarely fall next to the threshold, where a rounding mistake would show. */
    @Property
    void isReachedByTheFirstCentAtTheThresholdAndNotByTheOneBefore(
            @ForAll @LongRange(min = 1, max = LARGEST_LIMIT) long limit, @ForAll Threshold threshold) {
        BigInteger[] parts = BigInteger.valueOf(limit)
                .multiply(BigInteger.valueOf(threshold.percent()))
                .divideAndRemainder(BigInteger.valueOf(100));
        long firstReached = parts[0].longValueExact() + (parts[1].signum() == 0 ? 0 : 1);

        assertThat(threshold.isReached(eur(firstReached), eur(limit))).isTrue();
        assertThat(threshold.isReached(eur(firstReached - 1), eur(limit))).isFalse();
    }

    @Example
    void eightyPercentOf300EurosIs240() {
        assertThat(Threshold.NEARLY_SPENT.isReached(eur(23999), eur(30000))).isFalse();
        assertThat(Threshold.NEARLY_SPENT.isReached(eur(24000), eur(30000))).isTrue();
        assertThat(Threshold.SPENT.isReached(eur(29999), eur(30000))).isFalse();
        assertThat(Threshold.SPENT.isReached(eur(30000), eur(30000))).isTrue();
    }

    private static Money eur(long minor) {
        return new Money(minor, Currency.getInstance("EUR"));
    }
}
