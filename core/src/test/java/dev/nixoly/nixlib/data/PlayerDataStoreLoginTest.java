package dev.nixoly.nixlib.data;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.MockPlugin;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import net.kyori.adventure.text.Component;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class PlayerDataStoreLoginTest {

    private final UUID id = UUID.randomUUID();
    private final Map<UUID, Integer> disk = new ConcurrentHashMap<>();
    private ServerMock server;
    private PlayerDataStore<int[]> store;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        store = PlayerDataStore.<int[]>builder("logins").loader(player -> new int[]{disk.getOrDefault(player, 0)})
                .saver((player, value) -> disk.put(player, value[0])).flushEvery(Duration.ZERO).build();
    }

    @AfterEach
    void tearDown() {
        store.close(Duration.ofSeconds(5));
        MockBukkit.unmock();
    }

    @Test
    void dataOfAPlayerWhoNeverJoinsIsUnloaded() throws Exception {
        store.load(id).get(5, TimeUnit.SECONDS);
        store.expectJoin(id, 50);

        for (int i = 0; i < 200 && store.isLoaded(id); i++) {
            Thread.sleep(20);
        }

        assertThat(store.isLoaded(id)).isFalse();
    }

    @Test
    void anEarlierLoginDoesNotUnloadTheNextOne() throws Exception {
        store.load(id).get(5, TimeUnit.SECONDS);
        store.expectJoin(id, 200);
        store.expectJoin(id, 60_000);
        Thread.sleep(400);
        assertThat(store.isLoaded(id)).isTrue();

        store.expectJoin(id, 200);
        store.unload(id).get(5, TimeUnit.SECONDS);
        store.load(id).get(5, TimeUnit.SECONDS);
        Thread.sleep(400);
        assertThat(store.isLoaded(id)).isTrue();
    }

    @Test
    void bindLoadsPlayersWhoAreAlreadyOnline() throws Exception {
        UUID online = server.addPlayer().getUniqueId();
        disk.put(online, 5);

        store.bind(MockBukkit.createMockPlugin());

        for (int i = 0; i < 200 && !store.isLoaded(online); i++) {
            Thread.sleep(20);
        }
        assertThat(store.get(online)).containsExactly(5);
    }

    @Test
    void secondLoginOfAnOnlinePlayerKeepsTheDataReady() throws Exception {
        store.bind(MockBukkit.createMockPlugin());
        PlayerMock player = server.addPlayer();
        store.load(player.getUniqueId()).get(5, TimeUnit.SECONDS);
        store.modify(player.getUniqueId(), value -> value[0] = 7);

        login(player.getUniqueId());
        player.disconnect();
        store.flush().get(5, TimeUnit.SECONDS);

        assertThat(store.get(player.getUniqueId())).containsExactly(7);
        assertThat(disk).containsEntry(player.getUniqueId(), 7);

        player.reconnect();
        player.disconnect();
        store.flush().get(5, TimeUnit.SECONDS);
        assertThat(store.isLoaded(player.getUniqueId())).isFalse();
    }

    @Test
    void refusedSecondLoginDoesNotKeepTheDataAfterTheQuit() throws Exception {
        MockPlugin plugin = MockBukkit.createMockPlugin();
        store.bind(plugin);
        server.getPluginManager().registerEvents(new AlreadyOnline(), plugin);
        PlayerMock player = server.addPlayer();
        store.load(player.getUniqueId()).get(5, TimeUnit.SECONDS);

        assertThat(login(player.getUniqueId())).isEqualTo(AsyncPlayerPreLoginEvent.Result.KICK_OTHER);
        player.disconnect();
        store.flush().get(5, TimeUnit.SECONDS);

        assertThat(store.isLoaded(player.getUniqueId())).isFalse();
    }

    @Test
    void secondLoginThatNeverJoinsDoesNotKeepTheDataAfterTheQuit() throws Exception {
        store.bind(MockBukkit.createMockPlugin());
        PlayerMock player = server.addPlayer();
        store.load(player.getUniqueId()).get(5, TimeUnit.SECONDS);

        store.expectJoin(player.getUniqueId(), 50);
        Thread.sleep(300);
        player.disconnect();
        store.flush().get(5, TimeUnit.SECONDS);

        assertThat(store.isLoaded(player.getUniqueId())).isFalse();
    }

    @Test
    void loginAfterOneThatNeverJoinedReadsTheDataAgain() throws Exception {
        store.bind(MockBukkit.createMockPlugin());
        login(id);
        disk.put(id, 5);

        login(id);

        assertThat(store.get(id)).containsExactly(5);
    }

    private AsyncPlayerPreLoginEvent.Result login(UUID player) throws Exception {
        AsyncPlayerPreLoginEvent event = new AsyncPlayerPreLoginEvent("Nix", InetAddress.getLoopbackAddress(), player);
        CompletableFuture.runAsync(() -> server.getPluginManager().callEvent(event)).get(10, TimeUnit.SECONDS);
        return event.getLoginResult();
    }

    public static final class AlreadyOnline implements Listener {

        @EventHandler(priority = EventPriority.HIGHEST)
        public void onPreLogin(AsyncPlayerPreLoginEvent event) {
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, Component.text("You are already online."));
        }
    }
}
