package dev.nixoly.nixlib.proxy;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.MockPlugin;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.events.Subscription;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProxyMessengerTest {

    private ServerMock server;
    private MockPlugin plugin;
    private ProxyMessenger messenger;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        plugin = MockBukkit.createMockPlugin("nixlib");
        NixLib.bootstrap(plugin);
        messenger = ProxyMessenger.register(plugin);
    }

    @AfterEach
    void tearDown() {
        ProxyMessenger.unregister();
        NixLib.shutdown();
        MockBukkit.unmock();
    }

    @Test
    void forwardFrameMatchesBungeeLayout() throws IOException {
        byte[] frame = ProxyMessenger.forwardFrame("ALL", "myplugin:sync", "hi".getBytes(StandardCharsets.UTF_8));

        DataInputStream in = new DataInputStream(new ByteArrayInputStream(frame));
        assertThat(in.readUTF()).isEqualTo("Forward");
        assertThat(in.readUTF()).isEqualTo("ALL");
        assertThat(in.readUTF()).isEqualTo("myplugin:sync");
        assertThat(in.readShort()).isEqualTo((short) 2);
        assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("hi");
        assertThatThrownBy(() -> ProxyMessenger.forwardFrame("ALL", "x", new byte[40_000]))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void listenerReceivesForwardedPayload() throws IOException {
        RecordingPlayer player = join("Alex");
        List<String> received = new ArrayList<>();
        Subscription sub = messenger.listen("myplugin:sync", data -> received.add(new String(data, StandardCharsets.UTF_8)));

        incoming(player, "myplugin:sync", "first");
        incoming(player, "other", "ignored");
        sub.close();
        incoming(player, "myplugin:sync", "after close");

        assertThat(received).containsExactly("first");
    }

    @Test
    void connectAndForwardGoThroughAPlayer() {
        RecordingPlayer player = join("Alex");

        messenger.connect(player, "lobby");
        messenger.forward("ALL", "myplugin:sync", new byte[]{1, 2});
        server.getScheduler().performTicks(1);

        assertThat(player.sent).hasSize(2);
        assertThat(player.sent.get(0)).isEqualTo(ProxyMessenger.frame("Connect", "lobby"));
        assertThat(player.sent.get(1)).isEqualTo(ProxyMessenger.forwardFrame("ALL", "myplugin:sync", new byte[]{1, 2}));
    }

    @Test
    void queuesUntilPlayerJoins() {
        for (int i = 0; i < ProxyMessenger.MAX_QUEUED + 5; i++) {
            messenger.forward("ALL", "myplugin:sync", new byte[]{(byte) i});
        }
        assertThat(messenger.queued()).isEqualTo(ProxyMessenger.MAX_QUEUED);

        RecordingPlayer player = join("Alex");
        server.getScheduler().performTicks(2);

        assertThat(messenger.queued()).isZero();
        assertThat(player.sent).hasSize(ProxyMessenger.MAX_QUEUED);
        assertThat(player.sent.get(0)).isEqualTo(ProxyMessenger.forwardFrame("ALL", "myplugin:sync", new byte[]{5}));
    }

    @Test
    void playerCountResolvesFuture() throws IOException {
        RecordingPlayer player = join("Alex");

        CompletableFuture<Integer> count = messenger.playerCount("lobby");
        CompletableFuture<List<String>> servers = messenger.servers();
        server.getScheduler().performTicks(1);
        assertThat(player.sent.get(0)).isEqualTo(ProxyMessenger.frame("PlayerCount", "lobby"));

        respond(player, out -> {
            out.writeUTF("PlayerCount");
            out.writeUTF("lobby");
            out.writeInt(12);
        });
        respond(player, out -> {
            out.writeUTF("GetServers");
            out.writeUTF("lobby, survival, creative");
        });

        assertThat(count).isCompletedWithValue(12);
        assertThat(servers).isCompletedWithValue(List.of("lobby", "survival", "creative"));
    }

    @Test
    void brokenListenerDoesNotStarveTheNextOne() throws IOException {
        RecordingPlayer player = join("Alex");
        List<String> received = new ArrayList<>();
        messenger.listen("myplugin:sync", data -> {
            throw new IllegalStateException("listener bug");
        });
        messenger.listen("myplugin:sync", data -> received.add(new String(data, StandardCharsets.UTF_8)));

        incoming(player, "myplugin:sync", "hello");

        assertThat(received).containsExactly("hello");
    }

    @Test
    void timedOutRequestsAreDropped() {
        join("Alex");
        messenger.requestTimeout(Duration.ofMillis(20));

        CompletableFuture<Integer> count = messenger.playerCount("nowhere");

        assertThatThrownBy(count::join).hasCauseInstanceOf(TimeoutException.class);
        assertThat(messenger.waitingRequests()).isZero();
    }

    private RecordingPlayer join(String name) {
        RecordingPlayer player = new RecordingPlayer(server, name);
        server.addPlayer(player);
        return player;
    }

    private void incoming(PlayerMock player, String channel, String payload) throws IOException {
        byte[] data = payload.getBytes(StandardCharsets.UTF_8);
        respond(player, out -> {
            out.writeUTF(channel);
            out.writeShort(data.length);
            out.write(data);
        });
    }

    private void respond(PlayerMock player, Writer writer) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            writer.write(out);
        }
        server.getMessenger().dispatchIncomingMessage(player, "bungeecord:main", bytes.toByteArray());
    }

    @FunctionalInterface
    private interface Writer {
        void write(DataOutputStream out) throws IOException;
    }

    private static final class RecordingPlayer extends PlayerMock {

        private final List<byte[]> sent = new ArrayList<>();

        RecordingPlayer(ServerMock server, String name) {
            super(server, name);
        }

        @Override
        public void sendPluginMessage(@NotNull Plugin source, @NotNull String channel, byte @NotNull [] message) {
            if (ProxyMessenger.CHANNEL.equals(channel)) {
                sent.add(message);
            }
        }
    }
}
