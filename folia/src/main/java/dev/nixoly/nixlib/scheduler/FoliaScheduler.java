package dev.nixoly.nixlib.scheduler;

import io.papermc.paper.threadedregions.scheduler.AsyncScheduler;
import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;
import io.papermc.paper.threadedregions.scheduler.RegionScheduler;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.Plugin;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

public final class FoliaScheduler implements Scheduler {

    private static final long MS_PER_TICK = 50L;
    private static final int PRUNE_THRESHOLD = 128;

    private final Plugin plugin;
    private final GlobalRegionScheduler global;
    private final RegionScheduler region;
    private final AsyncScheduler async;
    private final Set<FoliaTask> tracked = ConcurrentHashMap.newKeySet();

    public FoliaScheduler(Plugin plugin) {
        this.plugin = plugin;
        this.global = Bukkit.getGlobalRegionScheduler();
        this.region = Bukkit.getRegionScheduler();
        this.async  = Bukkit.getAsyncScheduler();
    }

    @Override
    public Plugin plugin() { return plugin; }

    @Override
    public boolean isRegionThreaded() { return true; }

    @Override
    public ScheduledTask runGlobal(Runnable task) {
        return schedule(() -> new FoliaTask(global.run(plugin, t -> task.run())));
    }

    @Override
    public ScheduledTask runGlobalLater(Runnable task, long delayTicks) {
        return schedule(() -> new FoliaTask(global.runDelayed(plugin, t -> task.run(), Math.max(1, delayTicks))));
    }

    @Override
    public ScheduledTask runGlobalTimer(Runnable task, long delayTicks, long periodTicks) {
        return schedule(() -> track(new FoliaTask(global.runAtFixedRate(plugin, t -> task.run(),
                Math.max(1, delayTicks), Math.max(1, periodTicks)))));
    }

    @Override
    public ScheduledTask runAsync(Runnable task) {
        return schedule(() -> new FoliaTask(async.runNow(plugin, t -> task.run())));
    }

    @Override
    public ScheduledTask runAsyncLater(Runnable task, long delayTicks) {
        return schedule(() -> new FoliaTask(async.runDelayed(plugin, t -> task.run(),
                Math.max(1, delayTicks) * MS_PER_TICK, TimeUnit.MILLISECONDS)));
    }

    @Override
    public ScheduledTask runAsyncTimer(Runnable task, long delayTicks, long periodTicks) {
        return schedule(() -> track(new FoliaTask(async.runAtFixedRate(plugin, t -> task.run(),
                Math.max(1, delayTicks) * MS_PER_TICK,
                Math.max(1, periodTicks) * MS_PER_TICK,
                TimeUnit.MILLISECONDS))));
    }

    @Override
    public ScheduledTask runAt(Location location, Runnable task) {
        return schedule(() -> new FoliaTask(region.run(plugin, location, t -> task.run())));
    }

    @Override
    public ScheduledTask runAtLater(Location location, Runnable task, long delayTicks) {
        return schedule(() -> new FoliaTask(region.runDelayed(plugin, location, t -> task.run(), Math.max(1, delayTicks))));
    }

    @Override
    public ScheduledTask runAtTimer(Location location, Runnable task, long delayTicks, long periodTicks) {
        return schedule(() -> track(new FoliaTask(region.runAtFixedRate(plugin, location, t -> task.run(),
                Math.max(1, delayTicks), Math.max(1, periodTicks)))));
    }

    @Override
    public ScheduledTask runFor(Entity entity, Runnable task, Runnable retired) {
        if (entity == null) return runGlobal(task);
        return schedule(() -> {
            var raw = entity.getScheduler().run(plugin, t -> task.run(), retired);
            if (raw == null) {
                if (retired != null) retired.run();
                return ScheduledTask.CANCELLED;
            }
            return new FoliaTask(raw);
        });
    }

    @Override
    public ScheduledTask runForLater(Entity entity, Runnable task, long delayTicks) {
        if (entity == null) return runGlobalLater(task, delayTicks);
        return schedule(() -> {
            var raw = entity.getScheduler().runDelayed(plugin, t -> task.run(), null, Math.max(1, delayTicks));
            return raw == null ? ScheduledTask.CANCELLED : new FoliaTask(raw);
        });
    }

    @Override
    public ScheduledTask runForTimer(Entity entity, Consumer<ScheduledTask> task, Runnable retired, long delayTicks, long periodTicks) {
        FoliaTask handle = new FoliaTask(null);
        return schedule(() -> {
            if (entity == null) {
                handle.bind(global.runAtFixedRate(plugin, t -> task.accept(handle), Math.max(1, delayTicks), Math.max(1, periodTicks)));
                return track(handle);
            }
            Runnable onRetired = retired == null ? handle::cancel : () -> {
                handle.cancel();
                retired.run();
            };
            var raw = entity.getScheduler().runAtFixedRate(plugin, t -> task.accept(handle), onRetired,
                    Math.max(1, delayTicks), Math.max(1, periodTicks));
            if (raw == null) {
                if (retired != null) retired.run();
                return ScheduledTask.CANCELLED;
            }
            handle.bind(raw);
            return track(handle);
        });
    }

    @Override
    public void cancelAll() {
        global.cancelTasks(plugin);
        async.cancelTasks(plugin);
        for (FoliaTask task : tracked) {
            task.cancel();
        }
        tracked.clear();
    }

    private FoliaTask track(FoliaTask task) {
        if (tracked.size() >= PRUNE_THRESHOLD) {
            tracked.removeIf(FoliaTask::isCancelled);
        }
        tracked.add(task);
        if (task.isCancelled()) tracked.remove(task);
        return task;
    }

    private ScheduledTask schedule(Supplier<ScheduledTask> scheduling) {
        if (!plugin.isEnabled()) {
            return ScheduledTask.CANCELLED;
        }
        try {
            return scheduling.get();
        } catch (IllegalPluginAccessException disabledMeanwhile) {
            return ScheduledTask.CANCELLED;
        }
    }

    private final class FoliaTask implements ScheduledTask {
        private volatile io.papermc.paper.threadedregions.scheduler.ScheduledTask raw;
        private volatile boolean cancelled;

        FoliaTask(io.papermc.paper.threadedregions.scheduler.ScheduledTask raw) {
            this.raw = raw;
        }

        void bind(io.papermc.paper.threadedregions.scheduler.ScheduledTask raw) {
            this.raw = raw;
            if (cancelled) raw.cancel();
        }

        @Override
        public void cancel() {
            cancelled = true;
            tracked.remove(this);
            var current = raw;
            if (current != null) current.cancel();
        }

        @Override
        public boolean isCancelled() {
            var current = raw;
            return cancelled || (current != null && current.isCancelled());
        }

        @Override
        public boolean isRunning() {
            return raw != null && !isCancelled();
        }
    }
}
