package dev.nixoly.nixlib.scheduler;

import dev.nixoly.nixlib.NixLib;
import org.bukkit.entity.Entity;

import java.util.function.IntConsumer;

public final class Countdown {

    private static final long SECOND_TICKS = 20L;

    private final int seconds;
    private IntConsumer onTick = left -> {
    };
    private Runnable onFinish = () -> {
    };
    private Runnable onCancel = () -> {
    };
    private volatile ScheduledTask task;
    private volatile int remaining;
    private volatile boolean started;
    private volatile boolean done;

    private Countdown(int seconds) {
        this.seconds = seconds;
        this.remaining = seconds;
    }

    public static Countdown seconds(int seconds) {
        if (seconds < 1) {
            throw new IllegalArgumentException("seconds must be at least 1");
        }
        return new Countdown(seconds);
    }

    public Countdown onTick(IntConsumer onTick) {
        this.onTick = onTick;
        return this;
    }

    public Countdown onFinish(Runnable onFinish) {
        this.onFinish = onFinish;
        return this;
    }

    public Countdown onCancel(Runnable onCancel) {
        this.onCancel = onCancel;
        return this;
    }

    public synchronized Countdown start() {
        checkNotStarted();
        task = NixLib.get().scheduler().runGlobalTimer(this::step, 1L, SECOND_TICKS);
        return this;
    }

    public synchronized Countdown startFor(Entity entity) {
        checkNotStarted();
        task = NixLib.get().scheduler().runForTimer(entity, self -> step(), this::cancel, 1L, SECOND_TICKS);
        return this;
    }

    public void cancel() {
        ScheduledTask current;
        synchronized (this) {
            if (done || !started) {
                return;
            }
            done = true;
            current = task;
        }
        if (current != null) {
            current.cancel();
        }
        onCancel.run();
    }

    public int remaining() {
        return remaining;
    }

    public int seconds() {
        return seconds;
    }

    public boolean isRunning() {
        return started && !done;
    }

    private void step() {
        if (done) {
            return;
        }
        int left = remaining;
        if (left <= 0) {
            synchronized (this) {
                if (done) {
                    return;
                }
                done = true;
            }
            ScheduledTask current = task;
            if (current != null) {
                current.cancel();
            }
            onFinish.run();
            return;
        }
        try {
            onTick.accept(left);
        } finally {
            remaining = left - 1;
        }
    }

    private void checkNotStarted() {
        if (started) {
            throw new IllegalStateException("countdown already started");
        }
        started = true;
    }
}
