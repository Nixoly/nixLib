package dev.nixoly.nixlib.data;

import dev.nixoly.nixlib.NixLib;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class PlayerDataStore<T> implements AutoCloseable {

    public interface Saver<T> {

        void save(UUID id, T value);

        default void saveAll(Map<UUID, T> values) {
            values.forEach(this::save);
        }
    }

    private static final long LOCK_RETRY_MS = 100L;
    private static final long RECLAIM_MS = 3000L;
    private static final long NO_SHOW_MS = 300_000L;
    private static final long SLOW_FAILURE_NANOS = TimeUnit.SECONDS.toNanos(1L);

    private final String name;
    private final Function<UUID, T> loader;
    private final Saver<T> saver;
    private final Logger logger;
    private final DataLock lock;
    private final Duration lockWait;
    private final Duration loginTimeout;
    private final Component loginFailure;
    private final ScheduledThreadPoolExecutor worker;
    private final ThreadPoolExecutor loaders;
    private final ScheduledFuture<?> autoFlush;
    private final Map<UUID, Entry<T>> entries = new ConcurrentHashMap<>();
    private volatile Listener listener;
    private volatile boolean reclaimFailing;
    private volatile boolean closed;

    private PlayerDataStore(Builder<T> builder) {
        this.name = builder.name;
        this.loader = builder.loader;
        this.saver = builder.saver;
        this.logger = builder.logger;
        this.lock = builder.lock;
        this.lockWait = builder.lockWait;
        this.loginTimeout = builder.loginTimeout;
        this.loginFailure = builder.loginFailure;
        this.worker = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, name);
            thread.setDaemon(true);
            return thread;
        });
        worker.setRemoveOnCancelPolicy(true);
        worker.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        AtomicInteger loaderIds = new AtomicInteger();
        this.loaders = new ThreadPoolExecutor(builder.loadThreads, builder.loadThreads, 30L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(), runnable -> {
            Thread thread = new Thread(runnable, name + "-load-" + loaderIds.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        loaders.allowCoreThreadTimeOut(true);
        long period = builder.flushEvery.toMillis();
        this.autoFlush = period > 0L
                ? worker.scheduleWithFixedDelay(this::flushNow, period, period, TimeUnit.MILLISECONDS)
                : null;
        if (lock != null) {
            lock.onRequest(id -> later(() -> handOver(id), 0L));
        }
    }

    public static <T> Builder<T> builder(String name) {
        return new Builder<>(name);
    }

    public T get(UUID id) {
        Entry<T> entry = entries.get(id);
        return entry == null ? null : entry.value;
    }

    public boolean isLoaded(UUID id) {
        return get(id) != null;
    }

    public int size() {
        return entries.size();
    }

    public Collection<UUID> loadedIds() {
        return entries.keySet();
    }

    public CompletableFuture<T> load(UUID id) {
        return load(id, true);
    }

    private CompletableFuture<T> load(UUID id, boolean keep) {
        Objects.requireNonNull(id, "id");
        while (true) {
            Entry<T> entry = entries.get(id);
            if (entry != null) {
                synchronized (entry) {
                    if (entry.leaving) {
                        CompletableFuture<Void> left = new CompletableFuture<>();
                        submit(worker, () -> left.complete(null), left);
                        return left.thenCompose(done -> load(id, keep));
                    }
                    if (!entry.removed && !entry.handedOver) {
                        if (keep) {
                            entry.released = false;
                        }
                        return entry.future;
                    }
                    if (entry.handedOver) {
                        entry.removed = true;
                        entries.remove(id, entry);
                    }
                }
                continue;
            }
            Entry<T> created = new Entry<>();
            created.released = !keep && (Bukkit.getServer() == null || Bukkit.getPlayer(id) == null);
            if (entries.putIfAbsent(id, created) != null) {
                continue;
            }
            begin(id, created, System.nanoTime() + lockWait.toNanos());
            return created.future;
        }
    }

    private void begin(UUID id, Entry<T> entry, long deadline) {
        submit(loaders, () -> {
            try {
                if (lock != null && !lock.tryAcquire(id)) {
                    if (System.nanoTime() - deadline >= 0L) {
                        throw new IllegalStateException(id + " is still in use on another server");
                    }
                    lock.request(id);
                    worker.schedule(() -> begin(id, entry, deadline), LOCK_RETRY_MS, TimeUnit.MILLISECONDS);
                    return;
                }
                T value = Objects.requireNonNull(loader.apply(id), "loader returned null for " + id);
                boolean abandoned;
                synchronized (entry) {
                    entry.value = value;
                    abandoned = entry.removed;
                }
                entry.future.complete(value);
                if (abandoned) {
                    unlock(id);
                }
            } catch (Throwable error) {
                discard(id, entry);
                entry.future.completeExceptionally(error);
                unlock(id);
            }
        }, entry.future);
    }

    private void handOver(UUID id) {
        Entry<T> entry = entries.get(id);
        if (entry == null) {
            unlock(id);
            return;
        }
        synchronized (entry) {
            if (entry.handedOver || entry.removed || entry.value == null) {
                return;
            }
            entry.handedOver = true;
            entry.leaving = true;
        }
        boolean saved = false;
        try {
            saved = saveIfDirty(id, entry);
            if (saved) {
                later(() -> reclaim(id, entry), RECLAIM_MS);
                lock.release(id);
            }
        } finally {
            synchronized (entry) {
                entry.handedOver = saved;
                entry.leaving = false;
            }
        }
    }

    private void reclaim(UUID id, Entry<T> entry) {
        if (entries.get(id) != entry || !entry.handedOver) {
            return;
        }
        try {
            if (!lock.tryAcquire(id)) {
                later(() -> reclaim(id, entry), RECLAIM_MS);
                return;
            }
            T fresh = Objects.requireNonNull(loader.apply(id), "loader returned null for " + id);
            synchronized (entry) {
                entry.value = fresh;
                entry.future = CompletableFuture.completedFuture(fresh);
                entry.saved = entry.changes.get();
                entry.handedOver = false;
            }
            reclaimFailing = false;
        } catch (RuntimeException error) {
            if (!reclaimFailing) {
                reclaimFailing = true;
                report("Taking " + id + " back from another server failed, retrying every " + RECLAIM_MS + " ms", error);
            }
            unlock(id, entry);
            later(() -> reclaim(id, entry), RECLAIM_MS);
            return;
        }
        if (entries.get(id) != entry) {
            unlock(id);
        }
    }

    private void unlock(UUID id) {
        unlock(id, null);
    }

    private void unlock(UUID id, Entry<T> expected) {
        if (lock != null) {
            entries.compute(id, (key, current) -> {
                if (current == expected) {
                    lock.release(id);
                }
                return current;
            });
        }
    }

    private boolean mayWrite(UUID id, Entry<T> entry) {
        if (lock == null || lock.held(id)) {
            return true;
        }
        synchronized (entry) {
            entry.handedOver = true;
            entry.saved = entry.changes.get();
        }
        report("Lost the lock for " + id + ", its unsaved changes were dropped", null);
        later(() -> reclaim(id, entry), RECLAIM_MS);
        return false;
    }

    void expectJoin(UUID id, long waitMs) {
        Entry<T> entry = entries.get(id);
        if (entry == null) {
            return;
        }
        entry.expected = true;
        int login = entry.logins.incrementAndGet();
        later(() -> {
            if (entries.get(id) == entry && entry.logins.get() == login) {
                entry.expected = false;
                if (Bukkit.getPlayer(id) == null) {
                    unload(id);
                }
            }
        }, waitMs);
    }

    private void later(Runnable task, long delayMs) {
        try {
            worker.schedule(task, delayMs, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException closed) {
            Logger.getLogger(name).log(Level.FINE, "store closed", closed);
        }
    }

    public CompletableFuture<T> edit(UUID id, Consumer<T> change) {
        Objects.requireNonNull(change, "change");
        return load(id, false).thenCompose(value -> {
            Entry<T> entry = entries.get(id);
            try {
                if (closed) {
                    return CompletableFuture.failedFuture(new IllegalStateException(name + " is closed"));
                }
                if (entry != null && entry.handedOver) {
                    return CompletableFuture.failedFuture(new IllegalStateException(id + " is in use on another server"));
                }
                if (entry == null || entry.value != value || !apply(entry, value, change)) {
                    return edit(id, change);
                }
                return CompletableFuture.completedFuture(value);
            } finally {
                if (entry != null && entry.released) {
                    settle(id, entry);
                }
            }
        });
    }

    public void markDirty(UUID id) {
        Entry<T> entry = entries.get(id);
        if (entry != null) {
            synchronized (entry) {
                if (!entry.handedOver) {
                    entry.changes.incrementAndGet();
                }
            }
        }
    }

    public boolean modify(UUID id, Consumer<T> change) {
        Entry<T> entry = entries.get(id);
        T value = entry == null ? null : entry.value;
        return value != null && apply(entry, value, change);
    }

    private boolean apply(Entry<T> entry, T value, Consumer<T> change) {
        synchronized (entry) {
            if (closed || entry.removed || entry.handedOver) {
                return false;
            }
            change.accept(value);
            entry.changes.incrementAndGet();
            return true;
        }
    }

    public CompletableFuture<Void> unload(UUID id) {
        Entry<T> entry = entries.get(id);
        if (entry == null) {
            return CompletableFuture.completedFuture(null);
        }
        synchronized (entry) {
            entry.released = true;
        }
        return settle(id, entry);
    }

    private CompletableFuture<Void> settle(UUID id, Entry<T> entry) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        submit(worker, () -> {
            boolean settled;
            do {
                settled = !saveIfDirty(id, entry) || release(id, entry);
            } while (!settled);
            unlock(id);
            done.complete(null);
        }, done);
        return done;
    }

    private boolean release(UUID id, Entry<T> entry) {
        synchronized (entry) {
            if (!entry.released || entry.removed) {
                return true;
            }
            if (entry.value != null && !entry.handedOver && entry.changes.get() != entry.saved) {
                return false;
            }
            entry.removed = true;
            entries.remove(id, entry);
            return true;
        }
    }

    public void discard(UUID id) {
        Entry<T> entry = entries.get(id);
        if (entry != null) {
            discard(id, entry);
            if (lock != null) {
                later(() -> unlock(id), 0L);
            }
        }
    }

    public CompletableFuture<Void> flush() {
        CompletableFuture<Void> done = new CompletableFuture<>();
        submit(worker, () -> {
            flushNow();
            done.complete(null);
        }, done);
        return done;
    }

    public synchronized void bind(Plugin plugin) {
        if (listener != null) {
            return;
        }
        listener = new Binding();
        plugin.getServer().getPluginManager().registerEvents(listener, plugin);
        plugin.getServer().getOnlinePlayers().forEach(player -> joined(player.getUniqueId()));
    }

    public synchronized void unbind() {
        if (listener != null) {
            HandlerList.unregisterAll(listener);
            listener = null;
        }
    }

    public boolean close(Duration timeout) {
        unbind();
        if (autoFlush != null) {
            autoFlush.cancel(false);
        }
        loaders.shutdown();
        if (worker.isShutdown()) {
            return worker.isTerminated();
        }
        closed = true;
        try {
            worker.execute(() -> {
                flushNow();
                if (lock != null) {
                    entries.keySet().forEach(lock::release);
                }
            });
        } catch (RejectedExecutionException ignored) {
        }
        worker.shutdown();
        boolean finished = false;
        try {
            finished = worker.awaitTermination(timeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        List<UUID> unsaved = new ArrayList<>();
        entries.forEach((id, entry) -> {
            entry.future.completeExceptionally(new IllegalStateException(name + " is closed"));
            if (entry.value != null && !entry.handedOver && entry.changes.get() != entry.saved) {
                unsaved.add(id);
            }
        });
        if (unsaved.isEmpty()) {
            return finished;
        }
        report("Closed before " + unsaved.size() + " changed values were saved: " + unsaved, null);
        return false;
    }

    @Override
    public void close() {
        close(Duration.ofSeconds(30));
    }

    private void flushNow() {
        Map<UUID, T> dirty = new LinkedHashMap<>();
        Map<UUID, Long> versions = new LinkedHashMap<>();
        Map<UUID, Entry<T>> sources = new LinkedHashMap<>();
        for (Map.Entry<UUID, Entry<T>> e : entries.entrySet()) {
            Entry<T> entry = e.getValue();
            long version = entry.changes.get();
            if (entry.value != null && !entry.handedOver && version != entry.saved && mayWrite(e.getKey(), entry)) {
                dirty.put(e.getKey(), entry.value);
                versions.put(e.getKey(), version);
                sources.put(e.getKey(), entry);
            }
        }
        if (dirty.isEmpty()) {
            return;
        }
        try {
            saver.saveAll(dirty);
        } catch (Throwable error) {
            report("Saving " + dirty.size() + " values failed, retrying on the next flush", error);
            if (sources.size() > 1) {
                saveEach(sources);
            }
            return;
        }
        versions.forEach((id, version) -> {
            Entry<T> entry = sources.get(id);
            entry.saved = version;
            release(id, entry);
            unlock(id);
        });
    }

    private void saveEach(Map<UUID, Entry<T>> sources) {
        int failures = 0;
        for (Map.Entry<UUID, Entry<T>> e : sources.entrySet()) {
            long started = System.nanoTime();
            if (saveIfDirty(e.getKey(), e.getValue())) {
                failures = 0;
                release(e.getKey(), e.getValue());
                unlock(e.getKey());
            } else if ((++failures == 3 && !closed) || System.nanoTime() - started > SLOW_FAILURE_NANOS) {
                return;
            }
        }
    }

    private boolean saveIfDirty(UUID id, Entry<T> entry) {
        long version = entry.changes.get();
        if (entry.value == null || version == entry.saved || !mayWrite(id, entry)) {
            return true;
        }
        try {
            saver.save(id, entry.value);
            entry.saved = version;
            return true;
        } catch (Throwable error) {
            report("Saving " + id + " failed", error);
            return false;
        }
    }

    private void joined(UUID id) {
        load(id).whenComplete((value, error) -> {
            if (error != null) {
                report("Loading " + id + " failed", error);
            }
        });
        Entry<T> entry = entries.get(id);
        if (entry != null) {
            entry.expected = false;
        }
    }

    private void discard(UUID id, Entry<T> entry) {
        synchronized (entry) {
            entry.removed = true;
            entries.remove(id, entry);
        }
    }

    private void submit(Executor executor, Runnable task, CompletableFuture<?> onReject) {
        try {
            executor.execute(task);
        } catch (RejectedExecutionException e) {
            onReject.completeExceptionally(new IllegalStateException(name + " is closed", e));
        }
    }

    private void report(String message, Throwable error) {
        Logger target = logger;
        if (target == null) {
            target = NixLib.isBootstrapped() ? NixLib.logger() : Logger.getLogger(name);
        }
        target.log(Level.SEVERE, "[" + name + "] " + message, error);
    }

    private static final class Entry<T> {
        volatile CompletableFuture<T> future = new CompletableFuture<>();
        final AtomicLong changes = new AtomicLong();
        final AtomicInteger logins = new AtomicInteger();
        volatile T value;
        volatile long saved;
        volatile boolean handedOver;
        volatile boolean expected;
        volatile boolean released;
        boolean leaving;
        boolean removed;
    }

    private final class Binding implements Listener {

        @EventHandler(priority = EventPriority.HIGHEST)
        public void onPreLogin(AsyncPlayerPreLoginEvent event) {
            if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) {
                return;
            }
            try {
                UUID id = event.getUniqueId();
                Entry<T> earlier = entries.get(id);
                if (earlier != null && earlier.expected && Bukkit.getPlayer(id) == null) {
                    unload(id).get(loginTimeout.toMillis(), TimeUnit.MILLISECONDS);
                }
                load(id).get(loginTimeout.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, loginFailure);
            } catch (TimeoutException e) {
                report("Loading " + event.getUniqueId() + " took longer than " + loginTimeout.toMillis() + " ms", e);
                event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, loginFailure);
            } catch (Exception e) {
                report("Loading " + event.getUniqueId() + " failed", e);
                event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, loginFailure);
            }
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onPreLoginResult(AsyncPlayerPreLoginEvent event) {
            if (event.getLoginResult() == AsyncPlayerPreLoginEvent.Result.ALLOWED) {
                expectJoin(event.getUniqueId(), NO_SHOW_MS);
            } else if (Bukkit.getPlayer(event.getUniqueId()) == null) {
                unload(event.getUniqueId());
            }
        }

        @EventHandler(priority = EventPriority.LOWEST)
        public void onJoin(PlayerJoinEvent event) {
            joined(event.getPlayer().getUniqueId());
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onQuit(PlayerQuitEvent event) {
            UUID id = event.getPlayer().getUniqueId();
            Entry<T> entry = entries.get(id);
            if (entry != null && entry.expected) {
                settle(id, entry);
            } else {
                unload(id);
            }
        }
    }

    public static final class Builder<T> {

        private final String name;
        private Function<UUID, T> loader;
        private Saver<T> saver;
        private Logger logger;
        private Duration flushEvery = Duration.ofMinutes(5);
        private int loadThreads = 2;
        private DataLock lock;
        private Duration lockWait = Duration.ofSeconds(8);
        private Duration loginTimeout = Duration.ofSeconds(10);
        private Component loginFailure = Component.text("Your data could not be loaded. Please try again.");

        private Builder(String name) {
            this.name = Objects.requireNonNull(name, "name");
        }

        public Builder<T> loader(Function<UUID, T> loader) {
            this.loader = Objects.requireNonNull(loader, "loader");
            return this;
        }

        public Builder<T> saver(Saver<T> saver) {
            this.saver = Objects.requireNonNull(saver, "saver");
            return this;
        }

        public Builder<T> flushEvery(Duration period) {
            if (period.isNegative()) {
                throw new IllegalArgumentException("period must not be negative");
            }
            this.flushEvery = period;
            return this;
        }

        public Builder<T> loadThreads(int threads) {
            if (threads < 1) {
                throw new IllegalArgumentException("loadThreads must be at least 1, got " + threads);
            }
            this.loadThreads = threads;
            return this;
        }

        public Builder<T> lock(DataLock lock, Duration wait) {
            if (wait.isNegative()) {
                throw new IllegalArgumentException("wait must not be negative");
            }
            this.lock = Objects.requireNonNull(lock, "lock");
            this.lockWait = wait;
            return this;
        }

        public Builder<T> lock(DataLock lock) {
            return lock(lock, lockWait);
        }

        public Builder<T> loginTimeout(Duration timeout) {
            if (timeout.isNegative() || timeout.isZero()) {
                throw new IllegalArgumentException("timeout must be positive");
            }
            this.loginTimeout = timeout;
            return this;
        }

        public Builder<T> loginFailureMessage(Component message) {
            this.loginFailure = Objects.requireNonNull(message, "message");
            return this;
        }

        public Builder<T> logger(Logger logger) {
            this.logger = logger;
            return this;
        }

        public PlayerDataStore<T> build() {
            if (loader == null || saver == null) {
                throw new IllegalStateException("loader and saver are required");
            }
            return new PlayerDataStore<>(this);
        }
    }
}
