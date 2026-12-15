package dev.nixoly.nixlib.scheduler;

import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class GuardedScheduler implements Scheduler {

    private final Scheduler delegate;
    private final BooleanSupplier allowed;
    private final Logger logger;
    private volatile boolean stopped;

    public GuardedScheduler(Scheduler delegate, BooleanSupplier allowed, Logger logger) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.allowed = Objects.requireNonNull(allowed, "allowed");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    public static GuardedScheduler create(Plugin plugin) {
        return new GuardedScheduler(SchedulerProvider.create(plugin), plugin::isEnabled, plugin.getLogger());
    }

    public boolean allowsWork() {
        return !stopped && allowed.getAsBoolean();
    }

    public void stop() {
        stopped = true;
        delegate.cancelAll();
    }

    @Override
    public Plugin plugin() {
        return delegate.plugin();
    }

    @Override
    public boolean isRegionThreaded() {
        return delegate.isRegionThreaded();
    }

    @Override
    public ScheduledTask runGlobal(Runnable task) {
        return submit(() -> delegate.runGlobal(guard(task)));
    }

    @Override
    public ScheduledTask runGlobalLater(Runnable task, long delayTicks) {
        return submit(() -> delegate.runGlobalLater(guard(task), delayTicks));
    }

    @Override
    public ScheduledTask runGlobalTimer(Runnable task, long delayTicks, long periodTicks) {
        return submit(() -> delegate.runGlobalTimer(guard(task), delayTicks, periodTicks));
    }

    @Override
    public ScheduledTask runAsync(Runnable task) {
        return submit(() -> delegate.runAsync(guard(task)));
    }

    @Override
    public ScheduledTask runAsyncLater(Runnable task, long delayTicks) {
        return submit(() -> delegate.runAsyncLater(guard(task), delayTicks));
    }

    @Override
    public ScheduledTask runAsyncTimer(Runnable task, long delayTicks, long periodTicks) {
        return submit(() -> delegate.runAsyncTimer(guard(task), delayTicks, periodTicks));
    }

    @Override
    public ScheduledTask runAt(Location location, Runnable task) {
        return submit(() -> delegate.runAt(location, guard(task)));
    }

    @Override
    public ScheduledTask runAtLater(Location location, Runnable task, long delayTicks) {
        return submit(() -> delegate.runAtLater(location, guard(task), delayTicks));
    }

    @Override
    public ScheduledTask runAtTimer(Location location, Runnable task, long delayTicks, long periodTicks) {
        return submit(() -> delegate.runAtTimer(location, guard(task), delayTicks, periodTicks));
    }

    @Override
    public ScheduledTask runFor(Entity entity, Runnable task, Runnable retired) {
        return submit(() -> delegate.runFor(entity, guard(task), retired == null ? null : guard(retired)));
    }

    @Override
    public ScheduledTask runForLater(Entity entity, Runnable task, long delayTicks) {
        return submit(() -> delegate.runForLater(entity, guard(task), delayTicks));
    }

    @Override
    public ScheduledTask runForTimer(Entity entity, Consumer<ScheduledTask> task, Runnable retired, long delayTicks, long periodTicks) {
        return submit(() -> delegate.runForTimer(entity, handle -> run(() -> task.accept(handle)),
                retired == null ? null : guard(retired), delayTicks, periodTicks));
    }

    @Override
    public void cancelAll() {
        delegate.cancelAll();
    }

    private Runnable guard(Runnable task) {
        Objects.requireNonNull(task, "task");
        return () -> run(task);
    }

    private void run(Runnable task) {
        if (!allowsWork()) {
            return;
        }
        try {
            task.run();
        } catch (RuntimeException | LinkageError error) {
            logger.log(Level.SEVERE, "Scheduled task failed", error);
        }
    }

    private ScheduledTask submit(Supplier<ScheduledTask> scheduling) {
        if (!allowsWork()) {
            return ScheduledTask.CANCELLED;
        }
        ScheduledTask task;
        try {
            task = scheduling.get();
        } catch (RuntimeException error) {
            if (!allowsWork()) {
                return ScheduledTask.CANCELLED;
            }
            throw error;
        }
        if (!allowsWork()) {
            task.cancel();
            return ScheduledTask.CANCELLED;
        }
        return task;
    }
}
