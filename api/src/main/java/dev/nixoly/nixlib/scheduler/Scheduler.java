package dev.nixoly.nixlib.scheduler;

import dev.nixoly.nixlib.world.WorldThreadAccess;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;

import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

public interface Scheduler {

    Plugin plugin();

    ScheduledTask runGlobal(Runnable task);

    ScheduledTask runGlobalLater(Runnable task, long delayTicks);

    ScheduledTask runGlobalTimer(Runnable task, long delayTicks, long periodTicks);

    ScheduledTask runAsync(Runnable task);

    ScheduledTask runAsyncLater(Runnable task, long delayTicks);

    ScheduledTask runAsyncTimer(Runnable task, long delayTicks, long periodTicks);

    ScheduledTask runAt(Location location, Runnable task);

    ScheduledTask runAtLater(Location location, Runnable task, long delayTicks);

    ScheduledTask runAtTimer(Location location, Runnable task, long delayTicks, long periodTicks);

    default ScheduledTask runFor(Entity entity, Runnable task) {
        return runFor(entity, task, null);
    }

    ScheduledTask runFor(Entity entity, Runnable task, Runnable retired);

    ScheduledTask runForLater(Entity entity, Runnable task, long delayTicks);

    default ScheduledTask runForTimer(Entity entity, Consumer<ScheduledTask> task, long delayTicks, long periodTicks) {
        return runForTimer(entity, task, null, delayTicks, periodTicks);
    }

    ScheduledTask runForTimer(Entity entity, Consumer<ScheduledTask> task, Runnable retired, long delayTicks, long periodTicks);

    void cancelAll();

    boolean isRegionThreaded();

    default Executor globalExecutor() {
        return task -> requireAccepted(runGlobal(task));
    }

    default Executor regionExecutor(Location location) {
        return task -> requireAccepted(runAt(location, task));
    }

    default Executor entityExecutor(Entity entity) {
        return task -> requireAccepted(runFor(entity, task));
    }

    default boolean owns(Entity entity) {
        return WorldThreadAccess.canReadBlocks(entity);
    }

    default boolean owns(Location location) {
        return WorldThreadAccess.canReadBlocks(location);
    }

    private static void requireAccepted(ScheduledTask scheduled) {
        if (scheduled == ScheduledTask.CANCELLED) {
            throw new RejectedExecutionException("the plugin is disabled or the entity is gone");
        }
    }
}
