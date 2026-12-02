package dev.nixoly.nixlib.concurrent;

import dev.nixoly.nixlib.NixLib;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class TaskQueue implements AutoCloseable {

    private static final Duration DEFAULT_CLOSE_TIMEOUT = Duration.ofSeconds(30);

    private final String name;
    private final Logger logger;
    private final ThreadPoolExecutor executor;
    private final AtomicInteger pending = new AtomicInteger();
    private volatile Thread worker;

    public TaskQueue(String name) {
        this(name, null);
    }

    public TaskQueue(String name, Logger logger) {
        this.name = Objects.requireNonNull(name, "name");
        this.logger = logger;
        this.executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(), runnable -> {
            Thread thread = new Thread(runnable, name);
            thread.setDaemon(true);
            worker = thread;
            return thread;
        });
    }

    public String name() {
        return name;
    }

    public int pending() {
        return pending.get();
    }

    public boolean isClosed() {
        return executor.isShutdown();
    }

    public boolean isWorkerThread() {
        return Thread.currentThread() == worker;
    }

    public boolean execute(Runnable task) {
        Objects.requireNonNull(task, "task");
        return enqueue(() -> {
            try {
                task.run();
            } catch (Throwable error) {
                report(error);
            }
        });
    }

    public CompletableFuture<Void> submit(Runnable task) {
        Objects.requireNonNull(task, "task");
        return supply(() -> {
            task.run();
            return null;
        });
    }

    public <T> CompletableFuture<T> supply(Supplier<T> task) {
        Objects.requireNonNull(task, "task");
        CompletableFuture<T> future = new CompletableFuture<>();
        boolean queued = enqueue(() -> {
            try {
                future.complete(task.get());
            } catch (Throwable error) {
                future.completeExceptionally(error);
            }
        });
        if (!queued) {
            future.completeExceptionally(new RejectedExecutionException(name + " is closed"));
        }
        return future;
    }

    public boolean close(Duration timeout) {
        if (timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must not be negative");
        }
        executor.shutdown();
        if (isWorkerThread()) {
            return false;
        }
        try {
            return executor.awaitTermination(timeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @Override
    public void close() {
        close(DEFAULT_CLOSE_TIMEOUT);
    }

    private boolean enqueue(Runnable body) {
        pending.incrementAndGet();
        try {
            executor.execute(() -> {
                try {
                    body.run();
                } finally {
                    pending.decrementAndGet();
                }
            });
            return true;
        } catch (RejectedExecutionException e) {
            pending.decrementAndGet();
            return false;
        }
    }

    private void report(Throwable error) {
        Logger target = logger;
        if (target == null) {
            target = NixLib.isBootstrapped() ? NixLib.logger() : Logger.getLogger(name);
        }
        target.log(Level.SEVERE, "Task failed on " + name, error);
    }
}
