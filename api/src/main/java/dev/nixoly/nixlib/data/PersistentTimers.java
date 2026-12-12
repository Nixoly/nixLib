package dev.nixoly.nixlib.data;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.concurrent.Futures;
import dev.nixoly.nixlib.database.Database;
import dev.nixoly.nixlib.database.RecordTable;
import dev.nixoly.nixlib.scheduler.ScheduledTask;
import dev.nixoly.nixlib.utils.TimeUtils;
import dev.nixoly.nixlib.utils.Warnings;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.logging.Level;

public final class PersistentTimers {

    public record Job(String id, String type, String payload, Instant dueAt) {
    }

    record TimerRow(String id, String type, String payload, long dueAt) {
    }

    private final RecordTable<TimerRow> table;
    private final Database db;
    private final Map<String, Consumer<Job>> handlers = new ConcurrentHashMap<>();
    private final AtomicBoolean polling = new AtomicBoolean();
    private final Clock clock;
    private final Executor runner;
    private final CompletableFuture<Void> ready;
    private ScheduledTask timer;

    private PersistentTimers(Database db, String tableName, Clock clock, Executor runner) {
        this.db = db;
        this.table = RecordTable.of(db, tableName, TimerRow.class, "id");
        this.clock = clock;
        this.runner = runner;
        this.ready = table.createAsync();
        Futures.logFailure(ready, "create timer table " + tableName);
    }

    public static PersistentTimers create(Database db, String table) {
        return new PersistentTimers(Objects.requireNonNull(db, "db"), table, Clock.systemUTC(), null);
    }

    static PersistentTimers create(Database db, String table, Clock clock, Executor runner) {
        return new PersistentTimers(db, table, clock, runner);
    }

    public PersistentTimers handler(String type, Consumer<Job> handler) {
        handlers.put(checkType(type), Objects.requireNonNull(handler, "handler"));
        return this;
    }

    public CompletableFuture<String> schedule(String type, String payload, Duration delay) {
        return schedule(type, payload, clock.instant().plus(delay));
    }

    public CompletableFuture<String> schedule(String type, String payload, Instant dueAt) {
        TimerRow row = new TimerRow(UUID.randomUUID().toString(), checkType(type), payload == null ? "" : payload, dueAt.toEpochMilli());
        return ready.thenCompose(ignored -> table.saveAsync(row)).thenApply(ignored -> {
            scheduleLocalCheck(dueAt);
            return row.id();
        });
    }

    public CompletableFuture<Boolean> cancel(String id) {
        return ready.thenCompose(ignored -> table.deleteAsync(id));
    }

    public CompletableFuture<List<Job>> pending(String type) {
        return ready.thenCompose(ignored -> table.whereAsync("type = ? ORDER BY due_at", checkType(type)))
                .thenApply(rows -> rows.stream().map(PersistentTimers::job).toList());
    }

    public synchronized PersistentTimers start(Duration pollEvery) {
        if (timer == null) {
            long period = Math.max(1L, TimeUtils.toTicks(pollEvery));
            timer = NixLib.get().scheduler().runGlobalTimer(this::poll, 1L, period);
        }
        return this;
    }

    public synchronized void stop() {
        if (timer != null) {
            timer.cancel();
            timer = null;
        }
    }

    public CompletableFuture<Integer> poll() {
        if (!polling.compareAndSet(false, true)) {
            return CompletableFuture.completedFuture(0);
        }
        long now = clock.millis();
        CompletableFuture<Integer> run = ready
                .thenCompose(ignored -> CompletableFuture.supplyAsync(() -> claimDue(now), db.executor()))
                .thenApply(claimed -> {
                    claimed.forEach(this::dispatch);
                    return claimed.size();
                })
                .whenComplete((count, error) -> polling.set(false));
        Futures.logFailure(run, "poll persistent timers");
        return run;
    }

    private List<Job> claimDue(long now) {
        List<TimerRow> due = table.where("due_at <= ? ORDER BY due_at", now);
        List<Job> claimed = new ArrayList<>(due.size());
        for (TimerRow row : due) {
            if (!handlers.containsKey(row.type())) {
                Warnings.once("timer-type:" + row.type(), "No handler for persistent timer type '" + row.type()
                        + "'; its jobs stay queued until one is registered.");
                continue;
            }
            if (table.delete(row.id())) {
                claimed.add(job(row));
            }
        }
        return claimed;
    }

    private void dispatch(Job job) {
        Consumer<Job> handler = handlers.get(job.type());
        Runnable task = () -> {
            try {
                handler.accept(job);
            } catch (RuntimeException e) {
                NixLib.logger().log(Level.SEVERE, "Persistent timer " + job.type() + " (" + job.id() + ") failed", e);
            }
        };
        if (runner != null) {
            runner.execute(task);
        } else {
            NixLib.get().scheduler().runGlobal(task);
        }
    }

    private void scheduleLocalCheck(Instant dueAt) {
        if (runner != null || !NixLib.isBootstrapped()) {
            return;
        }
        long ticks = TimeUtils.toTicks(Duration.between(clock.instant(), dueAt));
        if (ticks < 600) {
            NixLib.get().scheduler().runGlobalLater(this::poll, Math.max(1L, ticks + 1));
        }
    }

    private static Job job(TimerRow row) {
        return new Job(row.id(), row.type(), row.payload(), Instant.ofEpochMilli(row.dueAt()));
    }

    private static String checkType(String type) {
        if (type == null || type.isEmpty() || type.length() > 64) {
            throw new IllegalArgumentException("timer type must be 1-64 characters, got " + type);
        }
        return type;
    }
}
