package dev.nixoly.nixlib.events;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

public final class Subscription implements AutoCloseable {

    private final AtomicReference<Runnable> onClose;

    private Subscription(Runnable onClose) {
        this.onClose = new AtomicReference<>(Objects.requireNonNull(onClose, "onClose"));
    }

    public static Subscription of(Runnable onClose) {
        return new Subscription(onClose);
    }

    public boolean active() {
        return onClose.get() != null;
    }

    @Override
    public void close() {
        Runnable action = onClose.getAndSet(null);
        if (action != null) {
            action.run();
        }
    }
}
