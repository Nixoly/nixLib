package dev.nixoly.nixlib.data;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.concurrent.Futures;
import dev.nixoly.nixlib.placeholders.PlaceholderRegistry;
import dev.nixoly.nixlib.scheduler.ScheduledTask;
import dev.nixoly.nixlib.utils.NumberUtils;
import dev.nixoly.nixlib.utils.TimeUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.DoubleFunction;
import java.util.function.Supplier;

public final class Leaderboard {

    public record Entry(String id, String name, double score) {
    }

    private record Snapshot(List<Entry> ranked, Map<String, Integer> ranks, Instant builtAt) {
        static final Snapshot EMPTY = new Snapshot(List.of(), Map.of(), Instant.EPOCH);
    }

    private final String name;
    private final Supplier<List<Entry>> source;
    private final int limit;
    private final boolean descending;
    private final Duration refreshEvery;
    private final Executor executor;
    private final String emptyName;
    private final DoubleFunction<String> scoreFormat;
    private volatile Snapshot snapshot = Snapshot.EMPTY;
    private CompletableFuture<Void> running;
    private ScheduledTask timer;

    private Leaderboard(Builder builder) {
        this.name = builder.name;
        this.source = Objects.requireNonNull(builder.source, "source");
        this.limit = builder.limit;
        this.descending = builder.descending;
        this.refreshEvery = builder.refreshEvery;
        this.executor = builder.executor;
        this.emptyName = builder.emptyName;
        this.scoreFormat = builder.scoreFormat;
    }

    public static Builder builder(String name) {
        return new Builder(name);
    }

    public String name() {
        return name;
    }

    public synchronized Leaderboard start() {
        if (timer == null) {
            long period = Math.max(1L, TimeUtils.toTicks(refreshEvery));
            timer = NixLib.get().scheduler().runGlobalTimer(this::refresh, 1L, period);
        }
        return this;
    }

    public synchronized void stop() {
        if (timer != null) {
            timer.cancel();
            timer = null;
        }
    }

    public synchronized CompletableFuture<Void> refresh() {
        if (running != null && !running.isDone()) {
            return running;
        }
        Executor target = executor != null ? executor : NixLib.get().io();
        running = CompletableFuture.runAsync(() -> snapshot = build(source.get()), target);
        Futures.logFailure(running, "refresh leaderboard " + name);
        return running;
    }

    public List<Entry> top(int count) {
        List<Entry> ranked = snapshot.ranked;
        return ranked.subList(0, Math.min(Math.max(0, count), ranked.size()));
    }

    public Entry at(int rank) {
        List<Entry> ranked = snapshot.ranked;
        return rank >= 1 && rank <= ranked.size() ? ranked.get(rank - 1) : null;
    }

    public int rankOf(String id) {
        Integer rank = snapshot.ranks.get(id);
        return rank == null ? -1 : rank;
    }

    public int size() {
        return snapshot.ranked.size();
    }

    public Instant lastUpdated() {
        return snapshot.builtAt;
    }

    public PlaceholderRegistry registerPlaceholders(PlaceholderRegistry registry) {
        String prefix = name + "_";
        registry.register(prefix + "name", (player, arg) -> {
            Entry entry = at(parseRank(arg));
            return entry == null ? emptyName : entry.name();
        });
        registry.register(prefix + "score", (player, arg) -> {
            Entry entry = at(parseRank(arg));
            return entry == null ? "0" : scoreFormat.apply(entry.score());
        });
        registry.register(prefix + "rank", (player, arg) -> {
            if (player == null) {
                return "-";
            }
            int rank = rankOf(player.getUniqueId().toString());
            return rank < 0 ? "-" : String.valueOf(rank);
        });
        return registry;
    }

    Snapshot build(List<Entry> entries) {
        List<Entry> sorted = new ArrayList<>(entries.size());
        for (Entry entry : entries) {
            if (entry != null && Double.isFinite(entry.score())) {
                sorted.add(entry);
            }
        }
        Comparator<Entry> byScore = Comparator.comparingDouble(Entry::score);
        sorted.sort((descending ? byScore.reversed() : byScore).thenComparing(Entry::name, Comparator.nullsLast(String::compareTo)));
        List<Entry> ranked = List.copyOf(sorted.subList(0, Math.min(limit, sorted.size())));
        Map<String, Integer> ranks = new HashMap<>(ranked.size() * 2);
        for (int i = 0; i < ranked.size(); i++) {
            ranks.putIfAbsent(ranked.get(i).id(), i + 1);
        }
        return new Snapshot(ranked, Map.copyOf(ranks), Instant.now());
    }

    private static String plainNumber(double value) {
        return value == Math.rint(value) && Math.abs(value) < 1e15
                ? String.valueOf((long) value)
                : NumberUtils.formatFixed(value, 2);
    }

    private static int parseRank(String arg) {
        if (arg == null) {
            return 1;
        }
        try {
            return Integer.parseInt(arg.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static final class Builder {

        private final String name;
        private Supplier<List<Entry>> source;
        private int limit = 100;
        private boolean descending = true;
        private Duration refreshEvery = Duration.ofMinutes(5);
        private Executor executor;
        private String emptyName = "---";
        private DoubleFunction<String> scoreFormat = Leaderboard::plainNumber;

        private Builder(String name) {
            if (name == null || !name.matches("[a-zA-Z0-9_-]+")) {
                throw new IllegalArgumentException("leaderboard name must be [a-zA-Z0-9_-]+, got " + name);
            }
            this.name = name;
        }

        public Builder source(Supplier<List<Entry>> source) {
            this.source = source;
            return this;
        }

        public Builder limit(int limit) {
            if (limit < 1) {
                throw new IllegalArgumentException("limit must be at least 1");
            }
            this.limit = limit;
            return this;
        }

        public Builder ascending() {
            this.descending = false;
            return this;
        }

        public Builder refreshEvery(Duration interval) {
            if (TimeUtils.toTicks(interval) < 1) {
                throw new IllegalArgumentException("refresh interval must be at least one tick");
            }
            this.refreshEvery = interval;
            return this;
        }

        public Builder executor(Executor executor) {
            this.executor = executor;
            return this;
        }

        public Builder emptyName(String text) {
            this.emptyName = Objects.requireNonNull(text, "text");
            return this;
        }

        public Builder scoreFormat(DoubleFunction<String> format) {
            this.scoreFormat = Objects.requireNonNull(format, "format");
            return this;
        }

        public Leaderboard build() {
            return new Leaderboard(this);
        }
    }
}
