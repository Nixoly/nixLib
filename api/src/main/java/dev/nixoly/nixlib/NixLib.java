package dev.nixoly.nixlib;

import dev.nixoly.nixlib.scheduler.Scheduler;
import dev.nixoly.nixlib.scheduler.SchedulerProvider;
import dev.nixoly.nixlib.version.ServerCapabilities;
import dev.nixoly.nixlib.version.ServerType;
import dev.nixoly.nixlib.version.ServerVersion;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class NixLib {

    private static final Duration IO_DRAIN_TIMEOUT = Duration.ofSeconds(10);

    private static volatile NixLib instance;

    private final Plugin plugin;
    private final Scheduler scheduler;
    private final ServerCapabilities capabilities;
    private final ExecutorService io;
    private final List<Runnable> shutdownHooks = new CopyOnWriteArrayList<>();

    private NixLib(Plugin plugin, ExecutorService io) {
        this.plugin = plugin;
        this.scheduler = SchedulerProvider.create(plugin);
        this.capabilities = detectCapabilities();
        this.io = io;
    }

    public static NixLib bootstrap(Plugin plugin) {
        return start(plugin, () -> {
            ExecutorService virtual = virtualThreads(plugin.getName());
            return virtual != null ? virtual : ioPool(plugin.getName(), defaultIoThreads());
        });
    }

    public static NixLib bootstrap(Plugin plugin, int ioThreads) {
        if (ioThreads < 1) {
            throw new IllegalArgumentException("ioThreads must be at least 1, got " + ioThreads);
        }
        return start(plugin, () -> ioPool(plugin.getName(), ioThreads));
    }

    private static synchronized NixLib start(Plugin plugin, Supplier<ExecutorService> io) {
        if (instance != null) {
            throw new IllegalStateException("nixLib already bootstrapped by " + instance.plugin.getName());
        }
        instance = new NixLib(plugin, io.get());
        plugin.getLogger().fine(
                "nixLib started on " + instance.capabilities + " (regionThreaded=" + instance.scheduler.isRegionThreaded() + ")"
        );
        return instance;
    }

    public static boolean isBootstrapped() {
        return instance != null;
    }

    public static synchronized void shutdown() {
        NixLib current = instance;
        if (current == null) return;
        for (Runnable hook : current.shutdownHooks) {
            try {
                hook.run();
            } catch (RuntimeException | LinkageError e) {
                logger().log(Level.SEVERE, "Shutdown hook failed", e);
            }
        }
        instance = null;
        current.scheduler.cancelAll();
        current.io.shutdown();
        try {
            if (!current.io.awaitTermination(IO_DRAIN_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
                int dropped = current.io.shutdownNow().size();
                current.plugin.getLogger().warning("nixLib IO work still running after "
                        + IO_DRAIN_TIMEOUT.toSeconds() + "s; " + dropped + " queued tasks dropped");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            current.io.shutdownNow();
        }
    }

    public static NixLib get() {
        NixLib current = instance;
        if (current == null) {
            throw new IllegalStateException("nixLib not bootstrapped; call NixLib.bootstrap(plugin) in onEnable()");
        }
        return current;
    }

    public static Logger logger() {
        NixLib current = instance;
        return current != null ? current.plugin.getLogger() : Logger.getLogger("nixLib");
    }

    public Plugin plugin() {
        return plugin;
    }

    public Scheduler scheduler() {
        return scheduler;
    }

    public ServerCapabilities capabilities() {
        return capabilities;
    }

    public ExecutorService io() {
        return io;
    }

    public void onShutdown(Runnable hook) {
        shutdownHooks.add(hook);
    }

    static int defaultIoThreads() {
        return Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
    }

    static ExecutorService virtualThreads(String owner) {
        try {
            Class<?> type = Class.forName("java.lang.Thread$Builder");
            Object builder = Thread.class.getMethod("ofVirtual").invoke(null);
            type.getMethod("name", String.class, long.class).invoke(builder, owner + "-io-", 1L);
            type.getMethod("uncaughtExceptionHandler", Thread.UncaughtExceptionHandler.class).invoke(builder, logUncaught(owner));
            ThreadFactory factory = (ThreadFactory) type.getMethod("factory").invoke(builder);
            Method perTask = Executors.class.getMethod("newThreadPerTaskExecutor", ThreadFactory.class);
            return (ExecutorService) perTask.invoke(null, factory);
        } catch (ReflectiveOperationException olderJava) {
            return null;
        }
    }

    private static Thread.UncaughtExceptionHandler logUncaught(String owner) {
        return (thread, error) -> Logger.getLogger(owner).log(Level.SEVERE, "Uncaught error on " + thread.getName(), error);
    }

    private static ThreadPoolExecutor ioPool(String owner, int threads) {
        AtomicInteger ids = new AtomicInteger();
        ThreadPoolExecutor pool = new ThreadPoolExecutor(threads, threads, 30L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(), runnable -> {
            Thread thread = new Thread(runnable, owner + "-io-" + ids.incrementAndGet());
            thread.setDaemon(true);
            thread.setUncaughtExceptionHandler(logUncaught(owner));
            return thread;
        });
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    private static ServerCapabilities detectCapabilities() {
        ServerType type = ServerType.detect();
        ServerVersion version;
        try {
            version = ServerVersion.parse(Bukkit.getBukkitVersion());
        } catch (RuntimeException e) {
            version = ServerVersion.V26_1;
        }
        return new ServerCapabilities(type, version);
    }
}
