package dev.nixoly.nixlib.concurrent;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.scheduler.ScheduledTask;
import dev.nixoly.nixlib.scheduler.Scheduler;
import org.bukkit.Location;
import org.bukkit.entity.Entity;

import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import java.util.logging.Level;

public final class Futures {

    private Futures() {
    }

    public static <T> CompletableFuture<T> io(Supplier<T> work) {
        Objects.requireNonNull(work, "work");
        return CompletableFuture.supplyAsync(work, NixLib.get().io());
    }

    public static CompletableFuture<Void> io(Runnable work) {
        Objects.requireNonNull(work, "work");
        return CompletableFuture.runAsync(work, NixLib.get().io());
    }

    public static <T> CompletableFuture<T> onGlobal(CompletableFuture<T> future) {
        Scheduler scheduler = NixLib.get().scheduler();
        return hop(future, (out, task) -> scheduler.runGlobal(task));
    }

    public static <T> CompletableFuture<T> onRegion(CompletableFuture<T> future, Location location) {
        Scheduler scheduler = NixLib.get().scheduler();
        return hop(future, (out, task) -> scheduler.runAt(location, task));
    }

    public static <T> CompletableFuture<T> onEntity(CompletableFuture<T> future, Entity entity) {
        Scheduler scheduler = NixLib.get().scheduler();
        return hop(future, (out, task) -> scheduler.runFor(entity, task,
                () -> out.completeExceptionally(new CancellationException(entity + " left before the result arrived"))));
    }

    public static <T> CompletableFuture<T> logFailure(CompletableFuture<T> future, String action) {
        return future.whenComplete((value, error) -> {
            if (error != null && !(unwrap(error) instanceof CancellationException)) {
                NixLib.logger().log(Level.SEVERE, action + " failed", unwrap(error));
            }
        });
    }

    public static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while (current instanceof CompletionException && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    private static <T> CompletableFuture<T> hop(CompletableFuture<T> future,
                                                BiFunction<CompletableFuture<T>, Runnable, ScheduledTask> dispatch) {
        CompletableFuture<T> out = new CompletableFuture<>();
        future.whenComplete((value, error) -> {
            if (dispatch.apply(out, () -> complete(out, value, error)) == ScheduledTask.CANCELLED) {
                complete(out, null, error != null ? error : new CancellationException("the plugin is disabled"));
            }
        });
        return out;
    }

    private static <T> void complete(CompletableFuture<T> out, T value, Throwable error) {
        if (error != null) {
            out.completeExceptionally(unwrap(error));
        } else {
            out.complete(value);
        }
    }
}
