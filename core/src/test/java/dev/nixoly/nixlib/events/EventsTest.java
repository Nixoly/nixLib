package dev.nixoly.nixlib.events;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import dev.nixoly.nixlib.NixLib;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class EventsTest {

    private ServerMock server;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        NixLib.bootstrap(MockBukkit.createMockPlugin("nixlib"));
    }

    @AfterEach
    void tearDown() {
        HandlerList.unregisterAll();
        NixLib.shutdown();
        MockBukkit.unmock();
    }

    @Test
    void stopsAfterCallLimit() {
        List<Integer> seen = new ArrayList<>();
        Subscription sub = Events.listen(PingEvent.class).expireAfterCalls(2).handler(e -> seen.add(e.value));

        fire(1);
        fire(2);
        fire(3);

        assertThat(seen).containsExactly(1, 2);
        assertThat(sub.active()).isFalse();
        assertThat(PingEvent.getHandlerList().getRegisteredListeners()).isEmpty();
    }

    @Test
    void filterSkipsEvents() {
        List<Integer> seen = new ArrayList<>();
        Events.listen(PingEvent.class)
                .filter(e -> e.value > 1)
                .filter(e -> e.value < 4)
                .handler(e -> seen.add(e.value));

        for (int i = 0; i < 6; i++) {
            fire(i);
        }

        assertThat(seen).containsExactly(2, 3);
    }

    @Test
    void closeUnregisters() {
        List<Integer> seen = new ArrayList<>();
        Subscription sub = Events.listen(PingEvent.class).handler(e -> seen.add(e.value));
        fire(1);
        sub.close();
        sub.close();
        fire(2);

        assertThat(seen).containsExactly(1);
        assertThat(sub.active()).isFalse();
        assertThat(PingEvent.getHandlerList().getRegisteredListeners()).isEmpty();
    }

    @Test
    void expiresAfterDuration() {
        List<Integer> seen = new ArrayList<>();
        Subscription sub = Events.listen(PingEvent.class).expireAfter(Duration.ofSeconds(1)).handler(e -> seen.add(e.value));

        fire(1);
        server.getScheduler().performTicks(21);
        fire(2);

        assertThat(seen).containsExactly(1);
        assertThat(sub.active()).isFalse();
    }

    @Test
    void ignoreCancelledSkipsCancelledEvents() {
        List<Integer> seen = new ArrayList<>();
        Events.listen(PingEvent.class).ignoreCancelled().handler(e -> seen.add(e.value));

        PingEvent cancelled = new PingEvent(1);
        cancelled.setCancelled(true);
        server.getPluginManager().callEvent(cancelled);
        fire(2);

        assertThat(seen).containsExactly(2);
    }

    private void fire(int value) {
        server.getPluginManager().callEvent(new PingEvent(value));
    }

    public static final class PingEvent extends Event implements Cancellable {

        private static final HandlerList HANDLERS = new HandlerList();

        private final int value;
        private boolean cancelled;

        PingEvent(int value) {
            this.value = value;
        }

        public static HandlerList getHandlerList() {
            return HANDLERS;
        }

        @Override
        public @NotNull HandlerList getHandlers() {
            return HANDLERS;
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }

        @Override
        public void setCancelled(boolean cancel) {
            this.cancelled = cancel;
        }
    }
}
