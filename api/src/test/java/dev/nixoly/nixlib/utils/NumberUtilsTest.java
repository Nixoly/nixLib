package dev.nixoly.nixlib.utils;

import java.util.SplittableRandom;
import java.util.Locale;
import java.text.DecimalFormatSymbols;
import java.text.DecimalFormat;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NumberUtilsTest {

    @Test
    void parsesIntegers() {
        assertThat(NumberUtils.tryInt("42")).contains(42);
        assertThat(NumberUtils.tryInt("  -7 ")).contains(-7);
        assertThat(NumberUtils.tryInt("oops")).isEmpty();
        assertThat(NumberUtils.tryInt(null)).isEmpty();
    }

    @Test
    void parsesOnlyFiniteDecimals() {
        assertThat(NumberUtils.tryDouble(" 2.5 ")).contains(2.5);
        assertThat(NumberUtils.tryDouble("-1e3")).contains(-1000.0);
        for (String text : new String[]{"NaN", "Infinity", "-Infinity", "1e400", "oops", ""}) {
            assertThat(NumberUtils.tryDouble(text)).as(text).isEmpty();
        }
        assertThat(NumberUtils.tryDouble(null)).isEmpty();
    }

    @Test
    void clampBounds() {
        assertThat(NumberUtils.clamp(50, 0, 10)).isEqualTo(10);
        assertThat(NumberUtils.clamp(-3, 0, 10)).isZero();
        assertThat(NumberUtils.clamp(5, 0, 10)).isEqualTo(5);
    }

    @Test
    void compactFormatting() {
        assertThat(NumberUtils.formatCompact(500)).isEqualTo("500");
        assertThat(NumberUtils.formatCompact(1500)).isEqualTo("1.5K");
        assertThat(NumberUtils.formatCompact(2_500_000)).isEqualTo("2.5M");
        assertThat(NumberUtils.formatCompact(7_000_000_000L)).isEqualTo("7B");
    }

    @Test
    void commasInLargeNumbers() {
        assertThat(NumberUtils.formatWithCommas(1234567)).isEqualTo("1,234,567");
    }

    @Test
    void percentFormatter() {
        assertThat(NumberUtils.formatPercent(0.5)).isEqualTo("50%");
        assertThat(NumberUtils.formatPercent(0.123)).isEqualTo("12.3%");
    }

    @Test
    void compactFormattingRollsOverAndKeepsTheSign() {
        assertThat(NumberUtils.formatCompact(999_999)).isEqualTo("1M");
        assertThat(NumberUtils.formatCompact(-1500)).isEqualTo("-1.5K");
        assertThat(NumberUtils.formatCompact(-999)).isEqualTo("-999");
        assertThat(NumberUtils.formatCompact(Long.MIN_VALUE)).startsWith("-9");
    }

    @Test
    void readsTheSameAsDecimalFormat() {
        DecimalFormat format = new DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(Locale.US));
        SplittableRandom random = new SplittableRandom(5);
        for (int i = 0; i < 200_000; i++) {
            long value = random.nextLong() >> random.nextInt(64);
            assertThat(NumberUtils.formatWithCommas(value)).isEqualTo(format.format(value));
            double ratio = i % 2 == 0 ? random.nextInt(200_000) / 200_00.0 : random.nextDouble(-2, 12);
            assertThat(NumberUtils.formatPercent(ratio)).isEqualTo(format.format(ratio * 100d) + "%");
        }
        for (long value : new long[]{0, 999, 1000, -999, -1000, Long.MIN_VALUE, Long.MAX_VALUE}) {
            assertThat(NumberUtils.formatWithCommas(value)).isEqualTo(format.format(value));
        }
    }

    @Test
    void compactRoundsLikeDecimalFormat() {
        DecimalFormat format = new DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(Locale.US));
        for (int value = 1_000; value < 999_995; value++) {
            assertThat(NumberUtils.formatCompact(value)).isEqualTo(format.format(value / 1000d) + "K");
        }
    }

    @Test
    void fixedDecimalsReadTheSameAsStringFormat() {
        SplittableRandom random = new SplittableRandom(9);
        double[] edges = {0D, -0D, 0.5D, 1.005D, 2.675D, -0.00001D, 0.125D, 999.995D, 1e9D, 1e300D, 29_999_999.99999D,
                Double.NaN, Double.NEGATIVE_INFINITY, Double.MIN_VALUE};
        for (int i = 0; i < 150_000; i++) {
            int decimals = random.nextInt(7);
            double value = i < edges.length * 7 ? edges[i % edges.length]
                    : i % 3 == 0 ? random.nextInt(-2_000_000, 2_000_000) / 2000D
                    : i % 3 == 1 ? (float) random.nextDouble(-360, 360) : random.nextDouble(-3e7, 3e7);
            assertThat(NumberUtils.formatFixed(value, decimals)).as("%s with %s decimals", value, decimals)
                    .isEqualTo(String.format(Locale.ROOT, "%." + decimals + "f", value));
        }
    }
}
