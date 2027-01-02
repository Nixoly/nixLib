package dev.nixoly.nixlib.proxy;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.events.Subscription;
import dev.nixoly.nixlib.utils.LogThrottle;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.JedisClientConfig;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiConsumer;
import java.util.logging.Level;

public final class RedisMessenger implements AutoCloseable {

    private static final Duration STOP_WAIT = Duration.ofSeconds(2);

    private final String serverId;
    private final String prefix;
    private final boolean receiveOwn;
    private final Executor delivery;
    private final Executor publisher;
    private final LazyRedis pool;
    private final Map<String, List<BiConsumer<String, String>>> listeners = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<Long>> sending = new ConcurrentHashMap<>();
    private final LogThrottle log = new LogThrottle(NixLib.logger(), Duration.ofMinutes(1));
    private final RedisSubscriber subscriber;

    private RedisMessenger(Builder builder) {
        this.serverId = builder.serverId;
        this.prefix = builder.prefix + ":";
        this.receiveOwn = builder.receiveOwn;
        this.delivery = builder.delivery;
        this.publisher = builder.publisher;
        RedisOptions options = builder.options;
        JedisClientConfig client = options.client(builder.prefix + "-" + serverId);
        this.pool = options.lazy(client);
        this.subscriber = new RedisSubscriber(builder.prefix + "-redis-subscriber", options, client, prefix + "*", true, this::receive,
                reason -> log.warn("lost", "Redis subscriber lost its connection to " + options.address + ", reconnecting: " + reason));
        subscriber.start();
    }

    public static Builder builder(String channelPrefix) {
        return new Builder(channelPrefix);
    }

    public String serverId() {
        return serverId;
    }

    public boolean connected() {
        return subscriber.connected();
    }

    public Subscription listen(String channel, BiConsumer<String, String> handler) {
        Objects.requireNonNull(handler, "handler");
        List<BiConsumer<String, String>> handlers = listeners.computeIfAbsent(checkChannel(channel), k -> new CopyOnWriteArrayList<>());
        handlers.add(handler);
        return Subscription.of(() -> handlers.remove(handler));
    }

    public CompletableFuture<Long> publish(String channel, String payload) {
        String wire = prefix + checkChannel(channel);
        String body = serverId + '\n' + Objects.requireNonNull(payload, "payload");
        Executor executor = publisherExecutor();
        CompletableFuture<Long> sent = sending.compute(wire, (key, before) ->
                (before == null ? CompletableFuture.<Long>completedFuture(null) : before)
                        .handleAsync((count, error) -> pool.get().publish(wire, body), executor));
        sent.whenComplete((count, error) -> sending.remove(wire, sent));
        return sent;
    }

    @Override
    public void close() {
        subscriber.close();
        try {
            CompletableFuture.allOf(sending.values().toArray(CompletableFuture[]::new)).get(STOP_WAIT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            log.warn("unsent", "Some Redis messages were not sent before closing: " + e);
        }
        pool.close();
    }

    private void receive(String wireChannel, String message) {
        if (!wireChannel.startsWith(prefix)) {
            return;
        }
        int split = message.indexOf('\n');
        if (split < 0) {
            return;
        }
        String sender = message.substring(0, split);
        if (!receiveOwn && sender.equals(serverId)) {
            return;
        }
        List<BiConsumer<String, String>> handlers = listeners.get(wireChannel.substring(prefix.length()));
        if (handlers == null || handlers.isEmpty()) {
            return;
        }
        String payload = message.substring(split + 1);
        Runnable dispatch = () -> {
            for (BiConsumer<String, String> handler : handlers) {
                try {
                    handler.accept(sender, payload);
                } catch (Throwable e) {
                    NixLib.logger().log(Level.SEVERE, "Redis listener for " + wireChannel + " failed", e);
                }
            }
        };
        try {
            if (delivery != null) {
                delivery.execute(dispatch);
            } else if (NixLib.isBootstrapped()) {
                NixLib.get().scheduler().runGlobal(dispatch);
            } else {
                dispatch.run();
            }
        } catch (RuntimeException e) {
            log.warn("deliver", "Could not deliver a message from Redis channel " + wireChannel + ": " + e);
        }
    }

    private Executor publisherExecutor() {
        if (publisher != null) {
            return publisher;
        }
        return NixLib.isBootstrapped() ? NixLib.get().io() : Runnable::run;
    }

    private static String checkChannel(String channel) {
        if (channel == null || channel.isEmpty() || channel.indexOf('*') >= 0) {
            throw new IllegalArgumentException("channel must be non-empty and free of wildcards: " + channel);
        }
        return channel;
    }

    public static final class Builder {

        private final String prefix;
        private final RedisOptions options = new RedisOptions();
        private String serverId = UUID.randomUUID().toString();
        private boolean receiveOwn;
        private Executor delivery;
        private Executor publisher;

        private Builder(String prefix) {
            if (prefix == null || !prefix.matches("[a-zA-Z0-9_.-]+")) {
                throw new IllegalArgumentException("channel prefix must be [a-zA-Z0-9_.-]+, got " + prefix);
            }
            this.prefix = prefix;
        }

        public Builder address(String host, int port) {
            options.address = new HostAndPort(Objects.requireNonNull(host, "host"), port);
            return this;
        }

        public Builder password(String password) {
            return credentials(null, password);
        }

        public Builder credentials(String user, String password) {
            options.credentials(user, password);
            return this;
        }

        public Builder database(int database) {
            options.database = database;
            return this;
        }

        public Builder ssl(boolean ssl) {
            options.ssl = ssl;
            return this;
        }

        public Builder timeout(Duration timeout) {
            options.timeout(timeout);
            return this;
        }

        public Builder reconnectDelay(Duration delay) {
            options.reconnectDelay(delay, options.maxReconnectDelay);
            return this;
        }

        public Builder keepAlive(Duration interval) {
            options.keepAlive(interval);
            return this;
        }

        public Builder serverId(String id) {
            if (id == null || id.isEmpty() || id.indexOf('\n') >= 0) {
                throw new IllegalArgumentException("server id must be one non-empty line");
            }
            this.serverId = id;
            return this;
        }

        public Builder receiveOwnMessages(boolean receive) {
            this.receiveOwn = receive;
            return this;
        }

        public Builder deliverOn(Executor executor) {
            this.delivery = executor;
            return this;
        }

        public Builder publishOn(Executor executor) {
            this.publisher = executor;
            return this;
        }

        public RedisMessenger connect() {
            return new RedisMessenger(this);
        }
    }
}
