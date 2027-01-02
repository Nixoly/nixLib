package dev.nixoly.nixlib.data;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.concurrent.Futures;
import dev.nixoly.nixlib.database.Database;
import dev.nixoly.nixlib.database.RecordTable;
import dev.nixoly.nixlib.events.Events;
import dev.nixoly.nixlib.events.Subscription;
import dev.nixoly.nixlib.scheduler.ScheduledTask;
import dev.nixoly.nixlib.utils.TimeUtils;
import dev.nixoly.nixlib.utils.Warnings;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.Plugin;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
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
    private final Map<String, TimerRow> claimed = new ConcurrentHashMap<>();
    private final AtomicBoolean polling = new AtomicBoolean();
    private final Clock clock;
    private final Executor runner;
    private CompletableFuture<Void> ready;
    private ScheduledTask timer;
    private Subscription disableListener;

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
        return ready().thenCompose(ignored -> table.saveAsync(row)).thenApply(ignored -> {
            scheduleLocalCheck(dueAt);
            return row.id();
        });
    }

    public CompletableFuture<Boolean> cancel(String id) {
        return ready().thenCompose(ignored -> table.deleteAsync(id));
    }

    public CompletableFuture<List<Job>> pending(String type) {
        return ready().thenCompose(ignored -> table.whereAsync("type = ? ORDER BY due_at", checkType(type)))
                .thenApply(rows -> rows.stream().map(PersistentTimers::job).toList());
    }

    public synchronized PersistentTimers start(Duration pollEvery) {
        if (timer == null) {
            long period = Math.max(1L, TimeUtils.toTicks(pollEvery));
            timer = NixLib.get().scheduler().runGlobalTimer(this::poll, 1L, period);
            if (timer != ScheduledTask.CANCELLED) {
                Plugin plugin = NixLib.get().plugin();
                disableListener = Events.listen(PluginDisableEvent.class).filter(event -> event.getPlugin() == plugin)
                        .handler(event -> stop());
            }
        }
        return this;
    }

    public synchronized void stop() {
        if (timer != null) {
            timer.cancel();
            timer = null;
        }
        if (disableListener != null) {
            disableListener.close();
            disableListener = null;
        }
        List<TimerRow> unstarted = claimed.keySet().stream().map(claimed::remove).filter(Objects::nonNull).toList();
        if (!unstarted.isEmpty()) {
            Futures.logFailure(table.saveAllAsync(unstarted), "put " + unstarted.size() + " unstarted timer jobs back");
        }
    }

    public CompletableFuture<Integer> poll() {
        if (!polling.compareAndSet(false, true)) {
            return CompletableFuture.completedFuture(0);
        }
        long now = clock.millis();
        CompletableFuture<Integer> run = ready()
                .thenCompose(ignored -> CompletableFuture.supplyAsync(() -> runDue(now), db.executor()))
                .whenComplete((count, error) -> polling.set(false));
        Futures.logFailure(run, "poll persistent timers");
        return run;
    }

    private synchronized CompletableFuture<Void> ready() {
        if (ready.isCompletedExceptionally()) {
            ready = table.createAsync();
        }
        return ready;
    }

    private int runDue(long now) {
        int count = 0;
        for (TimerRow row : table.where("due_at <= ? ORDER BY due_at", now)) {
            if (!handlers.containsKey(row.type())) {
                Warnings.once("timer-type:" + row.type(), "No handler for persistent timer type '" + row.type()
                        + "'; its jobs stay queued until one is registered.");
                continue;
            }
            if (!table.delete(row.id())) {
                continue;
            }
            claimed.put(row.id(), row);
            if (!dispatch(row)) {
                if (claimed.remove(row.id()) != null) {
                    table.save(row);
                }
                break;
            }
            count++;
        }
        return count;
    }

    private boolean dispatch(TimerRow row) {
        Consumer<Job> handler = handlers.get(row.type());
        Runnable task = () -> {
            if (claimed.remove(row.id()) == null) {
                return;
            }
            try {
                handler.accept(job(row));
            } catch (RuntimeException e) {
                NixLib.logger().log(Level.SEVERE, "Persistent timer " + row.type() + " (" + row.id() + ") failed", e);
            }
        };
        if (runner != null) {
            runner.execute(task);
            return true;
        }
        return NixLib.isBootstrapped() && NixLib.get().scheduler().runGlobal(task) != ScheduledTask.CANCELLED;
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
