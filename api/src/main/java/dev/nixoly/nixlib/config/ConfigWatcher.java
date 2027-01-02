package dev.nixoly.nixlib.config;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.concurrent.Futures;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.time.Duration;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.stream.Stream;
import java.util.zip.CRC32;

public final class ConfigWatcher implements AutoCloseable {

    private static final long NOTHING = -2L;

    private final Plugin plugin;
    private final long debounceNanos;
    private final WatchService service;
    private final Map<WatchKey, Path> directories = new ConcurrentHashMap<>();
    private final List<Target> targets = new CopyOnWriteArrayList<>();
    private final Thread thread;
    private volatile boolean running = true;

    private ConfigWatcher(Plugin plugin, Duration debounce) {
        this.plugin = plugin;
        this.debounceNanos = debounce.toNanos();
        try {
            this.service = FileSystems.getDefault().newWatchService();
        } catch (IOException e) {
            throw new UncheckedIOException("could not start a file watcher", e);
        }
        this.thread = new Thread(this::loop, plugin.getName() + " config watcher");
        this.thread.setDaemon(true);
    }

    public static ConfigWatcher start(Plugin plugin) {
        return start(plugin, Duration.ofMillis(500));
    }

    public static ConfigWatcher start(Plugin plugin, Duration debounce) {
        Objects.requireNonNull(plugin, "plugin");
        if (debounce.isNegative()) {
            throw new IllegalArgumentException("debounce must not be negative");
        }
        ConfigWatcher watcher = new ConfigWatcher(plugin, debounce);
        watcher.thread.start();
        return watcher;
    }

    public ConfigWatcher watch(Config config, Runnable afterReload) {
        Path file = config.file();
        if (file == null) {
            throw new ConfigException("load the config before watching it");
        }
        return register(file, () -> config.loadAsync(file, afterReload), config::settledChecksum);
    }

    public ConfigWatcher watch(ConfigFile config) {
        return register(config.file(), config::reloadAsync, config::settledChecksum);
    }

    public ConfigWatcher watch(Path path, Runnable reload) {
        Objects.requireNonNull(reload, "reload");
        return register(path, () -> CompletableFuture.runAsync(reload, serverExecutor()), null);
    }

    private ConfigWatcher register(Path path, Supplier<CompletableFuture<?>> reload, LongSupplier settled) {
        Path absolute = path.toAbsolutePath().normalize();
        boolean directory = Files.isDirectory(absolute);
        Path dir = directory ? absolute : absolute.getParent();
        if (dir == null) {
            throw new IllegalArgumentException("cannot watch " + path);
        }
        try {
            Files.createDirectories(dir);
            WatchKey key = dir.register(service, StandardWatchEventKinds.ENTRY_CREATE,
                    StandardWatchEventKinds.ENTRY_MODIFY, StandardWatchEventKinds.ENTRY_DELETE);
            directories.put(key, dir);
        } catch (IOException e) {
            throw new UncheckedIOException("could not watch " + dir, e);
        }
        Target target = new Target(absolute, directory, reload, settled);
        target.fingerprint = fingerprint(target);
        targets.add(target);
        return this;
    }

    @Override
    public void close() {
        running = false;
        try {
            service.close();
        } catch (IOException ignored) {
        }
    }

    private void loop() {
        Map<Target, Long> due = new HashMap<>();
        while (running) {
            WatchKey key;
            try {
                key = service.poll(waitMillis(due), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (ClosedWatchServiceException e) {
                return;
            }
            if (key != null) {
                collect(key, due);
            }
            fire(due);
        }
    }

    private void collect(WatchKey key, Map<Target, Long> due) {
        Path dir = directories.get(key);
        long deadline = System.nanoTime() + debounceNanos;
        for (WatchEvent<?> event : key.pollEvents()) {
            if (dir == null) {
                continue;
            }
            Path changed = event.kind() == StandardWatchEventKinds.OVERFLOW || !(event.context() instanceof Path name)
                    ? null
                    : dir.resolve(name);
            for (Target target : targets) {
                if (target.affectedBy(dir, changed)) {
                    due.put(target, deadline);
                }
            }
        }
        if (!key.reset()) {
            directories.remove(key);
        }
    }

    private void fire(Map<Target, Long> due) {
        long now = System.nanoTime();
        Iterator<Map.Entry<Target, Long>> it = due.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Target, Long> entry = it.next();
            if (entry.getValue() - now > 0L) {
                continue;
            }
            it.remove();
            Target target = entry.getKey();
            long seen = fingerprint(target);
            boolean halfWritten = target.settled != null && seen <= 0L;
            if (halfWritten || seen == target.known() || seen == target.loading) {
                continue;
            }
            target.loading = seen;
            reload(target).whenComplete((ignored, error) -> {
                if (error != null) {
                    plugin.getLogger().log(Level.WARNING, "Reloading " + target.path.getFileName()
                            + " failed, keeping the previous values: " + Futures.unwrap(error).getMessage());
                }
                target.fingerprint = error == null && target.settled == null ? fingerprint(target) : seen;
                target.loading = NOTHING;
            });
        }
    }

    private static CompletableFuture<?> reload(Target target) {
        try {
            return target.reload.get();
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    private Executor serverExecutor() {
        return NixLib.isBootstrapped()
                ? NixLib.get().scheduler().globalExecutor()
                : task -> plugin.getServer().getScheduler().runTask(plugin, task);
    }

    private long waitMillis(Map<Target, Long> due) {
        if (due.isEmpty()) {
            return 1000L;
        }
        long now = System.nanoTime();
        long nearest = Long.MAX_VALUE;
        for (long deadline : due.values()) {
            nearest = Math.min(nearest, deadline - now);
        }
        return Math.max(1L, TimeUnit.NANOSECONDS.toMillis(nearest) + 1L);
    }

    private static long fingerprint(Target target) {
        CRC32 crc = new CRC32();
        try {
            if (!target.directory) {
                if (!Files.isRegularFile(target.path)) {
                    return -1L;
                }
                crc.update(Files.readAllBytes(target.path));
                return crc.getValue();
            }
            try (Stream<Path> files = Files.list(target.path)) {
                for (Path file : (Iterable<Path>) files.filter(Target::isYaml).sorted()::iterator) {
                    crc.update(file.getFileName().toString().getBytes(StandardCharsets.UTF_8));
                    crc.update(Files.readAllBytes(file));
                }
            }
            return crc.getValue();
        } catch (IOException e) {
            return -1L;
        }
    }

    private static final class Target {

        private final Path path;
        private final boolean directory;
        private final Supplier<CompletableFuture<?>> reload;
        private final LongSupplier settled;
        private volatile long fingerprint;
        private volatile long loading = NOTHING;

        private Target(Path path, boolean directory, Supplier<CompletableFuture<?>> reload, LongSupplier settled) {
            this.path = path;
            this.directory = directory;
            this.reload = reload;
            this.settled = settled;
        }

        private long known() {
            return settled == null ? fingerprint : settled.getAsLong();
        }

        private boolean affectedBy(Path dir, Path changed) {
            if (directory) {
                return dir.equals(path) && (changed == null || isYaml(changed));
            }
            return changed == null ? dir.equals(path.getParent()) : changed.equals(path);
        }

        private static boolean isYaml(Path file) {
            String name = file.getFileName().toString();
            return name.endsWith(".yml") || name.endsWith(".yaml");
        }
    }
}
