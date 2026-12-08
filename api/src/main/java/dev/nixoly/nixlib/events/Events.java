package dev.nixoly.nixlib.events;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.scheduler.ScheduledTask;
import dev.nixoly.nixlib.utils.TimeUtils;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Predicate;

public final class Events {

    private Events() {
    }

    public static <T extends Event> Builder<T> listen(Class<T> type) {
        return new Builder<>(Objects.requireNonNull(type, "type"));
    }

    public static final class Builder<T extends Event> {

        private final Class<T> type;
        private EventPriority priority = EventPriority.NORMAL;
        private boolean ignoreCancelled;
        private Predicate<? super T> filter;
        private Duration expireAfter;
        private int maxCalls;

        private Builder(Class<T> type) {
            this.type = type;
        }

        public Builder<T> priority(EventPriority priority) {
            this.priority = Objects.requireNonNull(priority, "priority");
            return this;
        }

        public Builder<T> ignoreCancelled() {
            this.ignoreCancelled = true;
            return this;
        }

        public Builder<T> filter(Predicate<? super T> filter) {
            Objects.requireNonNull(filter, "filter");
            Predicate<? super T> previous = this.filter;
            this.filter = previous == null ? filter : event -> previous.test(event) && filter.test(event);
            return this;
        }

        public Builder<T> expireAfter(Duration duration) {
            if (TimeUtils.toTicks(duration) <= 0L) {
                throw new IllegalArgumentException("expireAfter must be at least one tick");
            }
            this.expireAfter = duration;
            return this;
        }

        public Builder<T> expireAfterCalls(int calls) {
            if (calls < 1) {
                throw new IllegalArgumentException("calls must be at least 1");
            }
            this.maxCalls = calls;
            return this;
        }

        public Subscription handler(Consumer<? super T> handler) {
            Objects.requireNonNull(handler, "handler");
            NixLib lib = NixLib.get();
            Plugin plugin = lib.plugin();
            Registration<T> registration = new Registration<>(type, filter, handler, maxCalls);
            Subscription subscription = Subscription.of(registration::unregister);
            registration.subscription = subscription;
            plugin.getServer().getPluginManager()
                    .registerEvent(type, registration, priority, registration, plugin, ignoreCancelled);
            if (expireAfter != null) {
                registration.expiry = lib.scheduler().runGlobalLater(subscription::close, TimeUtils.toTicks(expireAfter));
                if (!subscription.active()) {
                    registration.expiry.cancel();
                }
            }
            return subscription;
        }
    }

    private static final class Registration<T extends Event> implements Listener, EventExecutor {

        private final Class<T> type;
        private final Predicate<? super T> filter;
        private final Consumer<? super T> handler;
        private final int maxCalls;
        private final AtomicInteger calls = new AtomicInteger();
        private volatile Subscription subscription;
        private volatile ScheduledTask expiry;

        private Registration(Class<T> type, Predicate<? super T> filter, Consumer<? super T> handler, int maxCalls) {
            this.type = type;
            this.filter = filter;
            this.handler = handler;
            this.maxCalls = maxCalls;
        }

        @Override
        public void execute(Listener listener, Event event) {
            if (!type.isInstance(event)) {
                return;
            }
            Subscription current = subscription;
            if (current == null || !current.active()) {
                return;
            }
            T typed = type.cast(event);
            if (filter != null && !filter.test(typed)) {
                return;
            }
            if (maxCalls > 0) {
                int call = calls.incrementAndGet();
                if (call > maxCalls) {
                    return;
                }
                if (call == maxCalls) {
                    current.close();
                }
            }
            handler.accept(typed);
        }

        private void unregister() {
            HandlerList.unregisterAll(this);
            ScheduledTask task = expiry;
            if (task != null) {
                task.cancel();
            }
        }
    }
}
