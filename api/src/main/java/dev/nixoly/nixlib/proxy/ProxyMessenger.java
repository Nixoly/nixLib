package dev.nixoly.nixlib.proxy;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.events.Events;
import dev.nixoly.nixlib.events.Subscription;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.logging.Level;

public final class ProxyMessenger {

    static final String CHANNEL = "BungeeCord";
    static final int MAX_QUEUED = 100;

    private static ProxyMessenger instance;

    private final Plugin plugin;
    private final PluginMessageListener incoming = (channel, player, message) -> receive(message);
    private final Map<String, List<Consumer<byte[]>>> listeners = new ConcurrentHashMap<>();
    private final Map<String, ConcurrentLinkedQueue<CompletableFuture<Object>>> pending = new ConcurrentHashMap<>();
    private final Deque<byte[]> queue = new ArrayDeque<>();
    private final Subscription joins;
    private volatile Duration requestTimeout = Duration.ofSeconds(5);
    private volatile int maxQueued = MAX_QUEUED;

    private ProxyMessenger(Plugin plugin) {
        this.plugin = plugin;
        plugin.getServer().getMessenger().registerOutgoingPluginChannel(plugin, CHANNEL);
        plugin.getServer().getMessenger().registerIncomingPluginChannel(plugin, CHANNEL, incoming);
        this.joins = Events.listen(PlayerJoinEvent.class).handler(event -> {
            if (queued() > 0) {
                Player player = event.getPlayer();
                NixLib.get().scheduler().runForLater(player, () -> flush(player), 1L);
            }
        });
    }

    public static synchronized ProxyMessenger register(Plugin plugin) {
        if (instance == null) {
            instance = new ProxyMessenger(Objects.requireNonNull(plugin, "plugin"));
        }
        return instance;
    }

    public static synchronized void unregister() {
        if (instance == null) {
            return;
        }
        ProxyMessenger current = instance;
        instance = null;
        current.joins.close();
        current.plugin.getServer().getMessenger().unregisterIncomingPluginChannel(current.plugin, CHANNEL, current.incoming);
        current.plugin.getServer().getMessenger().unregisterOutgoingPluginChannel(current.plugin, CHANNEL);
        synchronized (current.queue) {
            current.queue.clear();
        }
        current.pending.values().forEach(futures -> futures.forEach(f -> f.cancel(false)));
        current.pending.clear();
    }

    public ProxyMessenger requestTimeout(Duration timeout) {
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        this.requestTimeout = timeout;
        return this;
    }

    public ProxyMessenger maxQueued(int frames) {
        if (frames < 0) {
            throw new IllegalArgumentException("frames must not be negative");
        }
        this.maxQueued = frames;
        return this;
    }

    public void connect(Player player, String server) {
        sendVia(player, frame("Connect", server));
    }

    public void forward(String server, String channel, byte[] data) {
        send(forwardFrame(server, channel, data));
    }

    public Subscription listen(String channel, Consumer<byte[]> handler) {
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(handler, "handler");
        List<Consumer<byte[]>> handlers = listeners.computeIfAbsent(channel, k -> new CopyOnWriteArrayList<>());
        handlers.add(handler);
        return Subscription.of(() -> handlers.remove(handler));
    }

    public CompletableFuture<Integer> playerCount(String server) {
        return request("PlayerCount:" + server, frame("PlayerCount", server));
    }

    public CompletableFuture<List<String>> servers() {
        return request("GetServers", frame("GetServers"));
    }

    public CompletableFuture<String> serverName() {
        return request("GetServer", frame("GetServer"));
    }

    int queued() {
        synchronized (queue) {
            return queue.size();
        }
    }

    int waitingRequests() {
        int total = 0;
        for (ConcurrentLinkedQueue<CompletableFuture<Object>> waiting : pending.values()) {
            total += waiting.size();
        }
        return total;
    }

    @SuppressWarnings("unchecked")
    private <T> CompletableFuture<T> request(String key, byte[] frame) {
        CompletableFuture<Object> future = new CompletableFuture<>();
        ConcurrentLinkedQueue<CompletableFuture<Object>> waiting = pending.computeIfAbsent(key, k -> new ConcurrentLinkedQueue<>());
        waiting.add(future);
        future.orTimeout(requestTimeout.toMillis(), TimeUnit.MILLISECONDS)
                .whenComplete((value, error) -> waiting.remove(future));
        send(frame);
        return (CompletableFuture<T>) (CompletableFuture<?>) future;
    }

    private void send(byte[] frame) {
        Iterator<? extends Player> online = Bukkit.getOnlinePlayers().iterator();
        if (!online.hasNext()) {
            synchronized (queue) {
                int limit = maxQueued;
                if (limit == 0) {
                    return;
                }
                while (queue.size() >= limit) {
                    queue.pollFirst();
                }
                queue.addLast(frame);
            }
            return;
        }
        sendVia(online.next(), frame);
    }

    private void sendVia(Player player, byte[] frame) {
        NixLib.get().scheduler().runFor(player, () -> player.sendPluginMessage(plugin, CHANNEL, frame));
    }

    private void flush(Player player) {
        List<byte[]> frames;
        synchronized (queue) {
            frames = new ArrayList<>(queue);
            queue.clear();
        }
        for (byte[] frame : frames) {
            player.sendPluginMessage(plugin, CHANNEL, frame);
        }
    }

    private void receive(byte[] message) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(message))) {
            String sub = in.readUTF();
            switch (sub) {
                case "PlayerCount" -> {
                    String server = in.readUTF();
                    complete("PlayerCount:" + server, in.readInt());
                }
                case "GetServers" -> complete("GetServers", List.of(in.readUTF().split(",\\s*")));
                case "GetServer" -> complete("GetServer", in.readUTF());
                default -> deliver(sub, in);
            }
        } catch (IOException e) {
            plugin.getLogger().log(Level.FINE, "Ignored a malformed proxy message", e);
        }
    }

    private void deliver(String channel, DataInputStream in) throws IOException {
        List<Consumer<byte[]>> handlers = listeners.get(channel);
        if (handlers == null || handlers.isEmpty()) {
            return;
        }
        int length = in.readShort();
        if (length < 0) {
            throw new IOException("negative payload length " + length);
        }
        byte[] data = new byte[length];
        in.readFully(data);
        for (Consumer<byte[]> handler : handlers) {
            try {
                handler.accept(Arrays.copyOf(data, data.length));
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.SEVERE, "Proxy listener for " + channel + " failed", e);
            }
        }
    }

    private void complete(String key, Object value) {
        ConcurrentLinkedQueue<CompletableFuture<Object>> futures = pending.get(key);
        if (futures == null) {
            return;
        }
        CompletableFuture<Object> future;
        while ((future = futures.poll()) != null) {
            if (future.complete(value)) {
                return;
            }
        }
    }

    static byte[] frame(String... parts) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(64);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            for (String part : parts) {
                out.writeUTF(part);
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return bytes.toByteArray();
    }

    static byte[] forwardFrame(String server, String channel, byte[] data) {
        Objects.requireNonNull(server, "server");
        Objects.requireNonNull(channel, "channel");
        if (data.length > Short.MAX_VALUE) {
            throw new IllegalArgumentException("forwarded data is limited to " + Short.MAX_VALUE + " bytes");
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(16 + data.length);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeUTF("Forward");
            out.writeUTF(server);
            out.writeUTF(channel);
            out.writeShort(data.length);
            out.write(data);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return bytes.toByteArray();
    }
}
