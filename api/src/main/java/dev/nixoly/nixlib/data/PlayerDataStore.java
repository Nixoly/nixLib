package dev.nixoly.nixlib.data;

import dev.nixoly.nixlib.NixLib;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashMap;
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

    private final String name;
    private final Function<UUID, T> loader;
    private final Saver<T> saver;
    private final Logger logger;
    private final Duration loginTimeout;
    private final Component loginFailure;
    private final ScheduledThreadPoolExecutor worker;
    private final ThreadPoolExecutor loaders;
    private final ScheduledFuture<?> autoFlush;
    private final Map<UUID, Entry<T>> entries = new ConcurrentHashMap<>();
    private volatile Listener listener;

    private PlayerDataStore(Builder<T> builder) {
        this.name = builder.name;
        this.loader = builder.loader;
        this.saver = builder.saver;
        this.logger = builder.logger;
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
        Objects.requireNonNull(id, "id");
        while (true) {
            Entry<T> entry = entries.get(id);
            if (entry != null) {
                synchronized (entry) {
                    if (!entry.removed) {
                        entry.released = false;
                        return entry.future;
                    }
                }
                continue;
            }
            Entry<T> created = new Entry<>();
            if (entries.putIfAbsent(id, created) != null) {
                continue;
            }
            submit(loaders, () -> {
                try {
                    T value = Objects.requireNonNull(loader.apply(id), "loader returned null for " + id);
                    created.value = value;
                    created.future.complete(value);
                } catch (Throwable error) {
                    discard(id, created);
                    created.future.completeExceptionally(error);
                }
            }, created.future);
            return created.future;
        }
    }

    public CompletableFuture<T> edit(UUID id, Consumer<T> change) {
        Objects.requireNonNull(change, "change");
        boolean retained = isLoaded(id);
        return load(id).thenCompose(value -> {
            Entry<T> entry = entries.get(id);
            if (entry == null || entry.value != value || !apply(entry, value, change)) {
                return edit(id, change);
            }
            if (!retained && (Bukkit.getServer() == null || Bukkit.getPlayer(id) == null)) {
                unload(id);
            }
            return CompletableFuture.completedFuture(value);
        });
    }

    public void markDirty(UUID id) {
        Entry<T> entry = entries.get(id);
        if (entry != null) {
            entry.changes.incrementAndGet();
        }
    }

    public boolean modify(UUID id, Consumer<T> change) {
        Entry<T> entry = entries.get(id);
        T value = entry == null ? null : entry.value;
        return value != null && apply(entry, value, change);
    }

    private static <T> boolean apply(Entry<T> entry, T value, Consumer<T> change) {
        synchronized (entry) {
            if (entry.removed) {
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
        CompletableFuture<Void> done = new CompletableFuture<>();
        submit(worker, () -> {
            boolean settled;
            do {
                settled = !saveIfDirty(id, entry) || release(id, entry);
            } while (!settled);
            done.complete(null);
        }, done);
        return done;
    }

    private boolean release(UUID id, Entry<T> entry) {
        synchronized (entry) {
            if (!entry.released || entry.removed) {
                return true;
            }
            if (entry.value != null && entry.changes.get() != entry.saved) {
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
        try {
            worker.execute(this::flushNow);
        } catch (RejectedExecutionException ignored) {
        }
        worker.shutdown();
        try {
            return worker.awaitTermination(timeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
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
            if (entry.value != null && version != entry.saved) {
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
            return;
        }
        versions.forEach((id, version) -> {
            Entry<T> entry = sources.get(id);
            entry.saved = version;
            release(id, entry);
        });
    }

    private boolean saveIfDirty(UUID id, Entry<T> entry) {
        long version = entry.changes.get();
        if (entry.value == null || version == entry.saved) {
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
        final CompletableFuture<T> future = new CompletableFuture<>();
        final AtomicLong changes = new AtomicLong();
        volatile T value;
        volatile long saved;
        boolean released;
        boolean removed;
    }

    private final class Binding implements Listener {

        @EventHandler(priority = EventPriority.HIGHEST)
        public void onPreLogin(AsyncPlayerPreLoginEvent event) {
            if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) {
                return;
            }
            try {
                load(event.getUniqueId()).get(loginTimeout.toMillis(), TimeUnit.MILLISECONDS);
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
            if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED
                    && Bukkit.getPlayer(event.getUniqueId()) == null) {
                unload(event.getUniqueId());
            }
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onQuit(PlayerQuitEvent event) {
            unload(event.getPlayer().getUniqueId());
        }
    }

    public static final class Builder<T> {

        private final String name;
        private Function<UUID, T> loader;
        private Saver<T> saver;
        private Logger logger;
        private Duration flushEvery = Duration.ofMinutes(5);
        private int loadThreads = 2;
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
