package dev.nixoly.nixlib.concurrent;

import dev.nixoly.nixlib.math.MathStatistics;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class ProfilerTest {

    @Test
    void reportsPercentilesPerSection() {
        Profiler profiler = Profiler.create();
        Profiler.Section save = profiler.section("save");
        for (int i = 1; i <= 100; i++) {
            save.record(i * 1_000_000L);
        }
        profiler.section("tick").record(500_000_000L);

        List<Profiler.Stats> report = profiler.report();

        assertThat(report).extracting(Profiler.Stats::name).containsExactly("save", "tick");
        Profiler.Stats stats = report.get(0);
        assertThat(stats.calls()).isEqualTo(100);
        assertThat(stats.averageMs()).isCloseTo(50.5, within(1e-9));
        assertThat(stats.p95Ms()).isCloseTo(95.05, within(1e-9));
        assertThat(stats.maxMs()).isEqualTo(100.0);
    }

    @Test
    void windowKeepsRecentSamplesButCountsAll() {
        Profiler profiler = Profiler.create(16);
        Profiler.Section section = profiler.section("x");
        for (int i = 0; i < 100; i++) {
            section.record(i < 84 ? 100_000_000L : 1_000_000L);
        }

        assertThat(section.stats().calls()).isEqualTo(100);
        assertThat(section.stats().p50Ms()).isEqualTo(1.0);
        profiler.reset();
        assertThat(profiler.report()).isEmpty();
    }

    @Test
    void disabledProfilerSkipsTiming() {
        Profiler profiler = Profiler.create();
        profiler.enabled(false);

        assertThat(profiler.time("x", () -> 7)).isEqualTo(7);
        assertThat(profiler.section("y").start()).isZero();
        assertThat(profiler.report()).isEmpty();
        assertThat(MathStatistics.percentile(new double[]{4, 1, 3, 2}, 4, 50)).isEqualTo(2.5);
    }
}
