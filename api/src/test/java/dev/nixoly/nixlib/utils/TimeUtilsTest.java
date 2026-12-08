package dev.nixoly.nixlib.utils;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TimeUtilsTest {

    @Test
    void parsesCompoundDuration() {
        assertThat(TimeUtils.parse("1d2h30m")).isEqualTo(Duration.ofDays(1).plusHours(2).plusMinutes(30));
        assertThat(TimeUtils.parse(" 1D 2h ")).isEqualTo(Duration.ofHours(26));
        assertThat(TimeUtils.parse("2w")).isEqualTo(Duration.ofDays(14));
        assertThat(TimeUtils.parse("1mo")).isEqualTo(Duration.ofDays(30));
        assertThat(TimeUtils.parse("1y")).isEqualTo(Duration.ofDays(365));
        assertThat(TimeUtils.parse("3 minutes")).isEqualTo(Duration.ofMinutes(3));
    }

    @Test
    void bareNumberIsSeconds() {
        assertThat(TimeUtils.parse("90")).isEqualTo(Duration.ofSeconds(90));
        assertThat(TimeUtils.parse("1m30")).isEqualTo(Duration.ofSeconds(90));
    }

    @Test
    void rejectsUnknownUnit() {
        assertThatThrownBy(() -> TimeUtils.parse("5x")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'x'");
        assertThatThrownBy(() -> TimeUtils.parse("h")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TimeUtils.parse("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TimeUtils.parse("-5m")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TimeUtils.parse("99999999999999999y")).isInstanceOf(IllegalArgumentException.class);
        assertThat(TimeUtils.tryParse("soon")).isEmpty();
        assertThat(TimeUtils.tryParse("10s")).contains(Duration.ofSeconds(10));
    }

    @Test
    void formatsLargestUnitsFirst() {
        Duration d = Duration.ofDays(1).plusHours(2).plusMinutes(30).plusSeconds(5);
        assertThat(TimeUtils.format(d)).isEqualTo("1d 2h 30m 5s");
        assertThat(TimeUtils.format(d, 2)).isEqualTo("1d 2h");
        assertThat(TimeUtils.format(Duration.ofDays(1).plusMinutes(30), 2)).isEqualTo("1d 30m");
        assertThat(TimeUtils.format(Duration.ZERO)).isEqualTo("0s");
        assertThat(TimeUtils.format(Duration.ofMillis(900))).isEqualTo("0s");
        assertThat(TimeUtils.format(Duration.ofMinutes(90), 3, new TimeUtils.Units("g", "sa", "dk", "sn")))
                .isEqualTo("1sa 30dk");
    }

    @Test
    void roundsTicksUp() {
        assertThat(TimeUtils.toTicks(Duration.ofSeconds(1))).isEqualTo(20L);
        assertThat(TimeUtils.toTicks(Duration.ofMillis(51))).isEqualTo(2L);
        assertThat(TimeUtils.toTicks(Duration.ofNanos(1))).isEqualTo(1L);
        assertThat(TimeUtils.toTicks(Duration.ZERO)).isZero();
    }

    @Test
    void formatsClock() {
        assertThat(TimeUtils.formatClock(Duration.ofSeconds(150))).isEqualTo("02:30");
        assertThat(TimeUtils.formatClock(Duration.ofHours(1).plusMinutes(2).plusSeconds(30))).isEqualTo("01:02:30");
        assertThat(TimeUtils.formatClock(Duration.ofHours(26))).isEqualTo("26:00:00");
        assertThat(TimeUtils.formatClock(Duration.ofSeconds(-5))).isEqualTo("00:00");
    }
}
