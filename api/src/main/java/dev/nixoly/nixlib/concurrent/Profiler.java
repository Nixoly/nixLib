package dev.nixoly.nixlib.concurrent;

import dev.nixoly.nixlib.math.MathStatistics;
import dev.nixoly.nixlib.utils.ColorUtils;
import net.kyori.adventure.audience.Audience;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

public final class Profiler {

    public record Stats(String name, long calls, double totalMs, double averageMs, double p50Ms, double p95Ms,
                        double p99Ms, double maxMs) {
    }

    private final Map<String, Section> sections = new ConcurrentHashMap<>();
    private final int window;
    private volatile boolean enabled = true;

    private Profiler(int window) {
        this.window = window;
    }

    public static Profiler create() {
        return new Profiler(1024);
    }

    public static Profiler create(int sampleWindow) {
        if (sampleWindow < 16) {
            throw new IllegalArgumentException("keep at least 16 samples per section");
        }
        return new Profiler(sampleWindow);
    }

    public Section section(String name) {
        return sections.computeIfAbsent(name, key -> new Section(key, window, this));
    }

    public void time(String name, Runnable task) {
        if (!enabled) {
            task.run();
            return;
        }
        Section section = section(name);
        long start = System.nanoTime();
        try {
            task.run();
        } finally {
            section.record(System.nanoTime() - start);
        }
    }

    public <T> T time(String name, Supplier<T> task) {
        if (!enabled) {
            return task.get();
        }
        Section section = section(name);
        long start = System.nanoTime();
        try {
            return task.get();
        } finally {
            section.record(System.nanoTime() - start);
        }
    }

    public boolean enabled() {
        return enabled;
    }

    public void enabled(boolean enabled) {
        this.enabled = enabled;
    }

    public void reset() {
        sections.values().forEach(Section::reset);
    }

    public List<Stats> report() {
        List<Stats> out = new ArrayList<>(sections.size());
        for (Section section : sections.values()) {
            Stats stats = section.stats();
            if (stats.calls() > 0) {
                out.add(stats);
            }
        }
        out.sort(Comparator.comparingDouble(Stats::totalMs).reversed());
        return out;
    }

    public void print(Audience to, int limit) {
        List<Stats> report = report();
        to.sendMessage(ColorUtils.translate("&6Timings &7(" + report.size() + " sections, ms)"));
        for (int i = 0; i < Math.min(limit, report.size()); i++) {
            Stats s = report.get(i);
            to.sendMessage(ColorUtils.translate(String.format(Locale.ROOT,
                    "&e%s &7calls &f%d &7avg &f%.3f &7p95 &f%.3f &7max &f%.3f &7total &f%.1f",
                    s.name(), s.calls(), s.averageMs(), s.p95Ms(), s.maxMs(), s.totalMs())));
        }
    }

    public static final class Section {

        private final String name;
        private final Profiler owner;
        private final long[] samples;
        private int cursor;
        private long calls;
        private long totalNanos;
        private long maxNanos;

        private Section(String name, int window, Profiler owner) {
            this.name = name;
            this.owner = owner;
            this.samples = new long[window];
        }

        public long start() {
            return owner.enabled ? System.nanoTime() : 0L;
        }

        public void stop(long start) {
            if (start != 0L) {
                record(System.nanoTime() - start);
            }
        }

        public synchronized void record(long nanos) {
            samples[cursor] = nanos;
            cursor = cursor + 1 == samples.length ? 0 : cursor + 1;
            calls++;
            totalNanos += nanos;
            if (nanos > maxNanos) {
                maxNanos = nanos;
            }
        }

        synchronized void reset() {
            cursor = 0;
            calls = 0;
            totalNanos = 0;
            maxNanos = 0;
        }

        public Stats stats() {
            double[] window;
            long count;
            long total;
            long max;
            synchronized (this) {
                count = calls;
                total = totalNanos;
                max = maxNanos;
                int filled = (int) Math.min(count, samples.length);
                window = new double[filled];
                for (int i = 0; i < filled; i++) {
                    window[i] = samples[i] / 1_000_000D;
                }
            }
            Arrays.sort(window);
            int n = window.length;
            return new Stats(name, count, total / 1_000_000D, count == 0 ? 0 : total / 1_000_000D / count,
                    MathStatistics.percentileOfSorted(window, n, 50), MathStatistics.percentileOfSorted(window, n, 95),
                    MathStatistics.percentileOfSorted(window, n, 99), max / 1_000_000D);
        }
    }
}
