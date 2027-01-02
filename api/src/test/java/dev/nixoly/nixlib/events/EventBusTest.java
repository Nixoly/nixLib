package dev.nixoly.nixlib.events;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EventBusTest {

    static final class HelloEvent {
        String text;
        HelloEvent(String text) { this.text = text; }
    }

    static final class CancellableSpawn implements Cancellable {
        boolean cancelled;
        public boolean isCancelled() { return cancelled; }
        public void setCancelled(boolean v) { cancelled = v; }
    }

    @Test
    void simpleHandlerFires() {
        EventBus bus = new EventBus();
        AtomicInteger calls = new AtomicInteger();
        bus.on(HelloEvent.class, e -> calls.incrementAndGet());

        bus.post(new HelloEvent("hi"));
        bus.post(new HelloEvent("ho"));

        assertThat(calls).hasValue(2);
    }

    interface Handles<T> {
        void handle(T event);
    }

    static final class HelloHandler implements Handles<HelloEvent> {
        final List<String> seen = new ArrayList<>();

        @Subscribe
        @Override
        public void handle(HelloEvent event) {
            seen.add(event.text);
        }
    }

    static class HiddenBase {
        final List<String> seen = new ArrayList<>();

        @Subscribe
        public void hello(HelloEvent event) {
            seen.add(event.text);
        }
    }

    public static final class ShownHandler extends HiddenBase {
    }

    @Test
    void genericHandlersRunOncePerEvent() {
        EventBus bus = new EventBus();
        HelloHandler handler = new HelloHandler();
        bus.subscribeAll(handler);

        bus.post(new HelloEvent("hi"));
        bus.post("not a greeting");

        assertThat(handler.seen).containsExactly("hi");
        assertThat(bus.listenerCount()).isEqualTo(1);
    }

    @Test
    void handlersOfAHiddenParentStillRun() {
        EventBus bus = new EventBus();
        ShownHandler handler = new ShownHandler();
        bus.subscribeAll(handler);

        bus.post(new HelloEvent("hi"));

        assertThat(handler.seen).containsExactly("hi");
    }

    @Test
    void higherPriorityRunsFirst() {
        EventBus bus = new EventBus();
        List<String> order = new ArrayList<>();
        bus.on(HelloEvent.class, 0, false, e -> order.add("low"));
        bus.on(HelloEvent.class, 100, false, e -> order.add("high"));

        bus.post(new HelloEvent("x"));
        assertThat(order).containsExactly("high", "low");
    }

    @Test
    void cancelledEventSkipsLaterHandlersUnlessOverridden() {
        EventBus bus = new EventBus();
        List<String> hits = new ArrayList<>();
        bus.on(CancellableSpawn.class, 10, false, e -> { hits.add("a"); e.setCancelled(true); });
        bus.on(CancellableSpawn.class, 5, false, e -> hits.add("b-skipped"));
        bus.on(CancellableSpawn.class, 0, true, e -> hits.add("c-forced"));

        bus.post(new CancellableSpawn());

        assertThat(hits).containsExactly("a", "c-forced");
    }

    @Test
    void subscribeAllScansAnnotatedMethods() {
        EventBus bus = new EventBus();
        AnnotatedListener listener = new AnnotatedListener();
        bus.subscribeAll(listener);

        bus.post(new HelloEvent("annotated"));
        assertThat(listener.received).isEqualTo("annotated");
    }

    @Test
    void invalidSubscribeMethodFails() {
        EventBus bus = new EventBus();
        assertThatThrownBy(() -> bus.subscribeAll(new BadListener()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void listenerCountReflectsRegistrations() {
        EventBus bus = new EventBus();
        bus.on(HelloEvent.class, e -> {});
        bus.on(HelloEvent.class, e -> {});
        bus.on(CancellableSpawn.class, e -> {});

        assertThat(bus.listenerCount()).isEqualTo(3);
        bus.clear();
        assertThat(bus.listenerCount()).isZero();
    }

    @Test
    void handlersForParentTypesReceiveSubclassEvents() {
        EventBus bus = new EventBus();
        List<String> seen = new ArrayList<>();
        bus.on(Object.class, e -> seen.add("object"));
        bus.on(Cancellable.class, 5, true, e -> seen.add("cancellable"));
        bus.on(CancellableSpawn.class, e -> seen.add("spawn"));

        bus.post(new CancellableSpawn());
        bus.post(new HelloEvent("x"));

        assertThat(seen).containsExactly("cancellable", "object", "spawn", "object");
    }

    @Test
    void failingHandlerDoesNotStopTheOthers() {
        EventBus bus = new EventBus();
        AtomicInteger calls = new AtomicInteger();
        bus.on(HelloEvent.class, 10, false, e -> {
            throw new IllegalStateException("broken listener");
        });
        bus.on(HelloEvent.class, e -> calls.incrementAndGet());

        bus.post(new HelloEvent("x"));

        assertThat(calls).hasValue(1);
    }

    @Test
    void closingASubscriptionRemovesOnlyThatHandler() {
        EventBus bus = new EventBus();
        AtomicInteger first = new AtomicInteger();
        AtomicInteger second = new AtomicInteger();
        Subscription sub = bus.on(HelloEvent.class, e -> first.incrementAndGet());
        bus.on(HelloEvent.class, e -> second.incrementAndGet());

        sub.close();
        bus.post(new HelloEvent("x"));

        assertThat(first).hasValue(0);
        assertThat(second).hasValue(1);
        assertThat(bus.listenerCount()).isEqualTo(1);
    }

    static final class AnnotatedListener {
        String received;

        @Subscribe(priority = 5)
        void onHello(HelloEvent event) {
            received = event.text;
        }
    }

    static final class BadListener {
        @Subscribe
        void noArgs() {}
    }

    @Test
    void postingWhileListenersChangeDoesNotDeadlock() throws InterruptedException {
        EventBus bus = new EventBus();
        Thread poster = new Thread(() -> {
            for (int i = 0; i < 20_000; i++) {
                bus.post(i % 2 == 0 ? new HelloEvent("x") : new CancellableSpawn());
            }
        });
        Thread changer = new Thread(() -> {
            for (int i = 0; i < 20_000; i++) {
                bus.on(HelloEvent.class, e -> { }).close();
            }
        });
        poster.setDaemon(true);
        changer.setDaemon(true);
        poster.start();
        changer.start();
        poster.join(TimeUnit.SECONDS.toMillis(20));
        changer.join(TimeUnit.SECONDS.toMillis(20));

        assertThat(poster.isAlive()).isFalse();
        assertThat(changer.isAlive()).isFalse();
    }
}
