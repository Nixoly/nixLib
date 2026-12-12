package dev.nixoly.nixlib.proxy;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.events.Subscription;
import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisClientConfig;
import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.JedisPubSub;
import redis.clients.jedis.exceptions.JedisException;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.logging.Level;

public final class RedisMessenger implements AutoCloseable {

    private final String serverId;
    private final String prefix;
    private final HostAndPort address;
    private final JedisClientConfig config;
    private final Duration reconnectDelay;
    private final boolean receiveOwn;
    private final Executor delivery;
    private final Executor publisher;
    private final JedisPooled pool;
    private final Map<String, List<BiConsumer<String, String>>> listeners = new ConcurrentHashMap<>();
    private final Thread subscriber;
    private final PubSub pubSub = new PubSub();
    private volatile boolean running = true;
    private volatile boolean connected;

    private RedisMessenger(Builder builder) {
        this.serverId = builder.serverId;
        this.prefix = builder.prefix + ":";
        this.address = new HostAndPort(builder.host, builder.port);
        DefaultJedisClientConfig.Builder client = DefaultJedisClientConfig.builder()
                .timeoutMillis((int) builder.timeout.toMillis())
                .database(builder.database)
                .clientName(builder.prefix + "-" + serverId);
        if (builder.password != null) {
            client.user(builder.user).password(builder.password);
        }
        this.config = client.ssl(builder.ssl).build();
        this.reconnectDelay = builder.reconnectDelay;
        this.receiveOwn = builder.receiveOwn;
        this.delivery = builder.delivery;
        this.publisher = builder.publisher;
        this.pool = new JedisPooled(address, config);
        this.subscriber = new Thread(this::subscribeLoop, builder.prefix + "-redis-subscriber");
        subscriber.setDaemon(true);
        subscriber.start();
    }

    public static Builder builder(String channelPrefix) {
        return new Builder(channelPrefix);
    }

    public String serverId() {
        return serverId;
    }

    public boolean connected() {
        return connected;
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
        return CompletableFuture.supplyAsync(() -> pool.publish(wire, body), publisherExecutor());
    }

    @Override
    public void close() {
        running = false;
        if (pubSub.isSubscribed()) {
            try {
                pubSub.punsubscribe();
            } catch (JedisException ignored) {
                subscriber.interrupt();
            }
        }
        subscriber.interrupt();
        pool.close();
    }

    private void subscribeLoop() {
        boolean warned = false;
        while (running) {
            try (Jedis jedis = new Jedis(address, config)) {
                warned = false;
                jedis.psubscribe(pubSub, prefix + "*");
            } catch (JedisException e) {
                if (running && !warned) {
                    NixLib.logger().log(Level.WARNING, "Redis subscriber lost its connection to " + address
                            + ", retrying every " + reconnectDelay.toSeconds() + "s: " + e.getMessage());
                    warned = true;
                }
            } finally {
                connected = false;
            }
            if (!running) {
                return;
            }
            try {
                Thread.sleep(reconnectDelay.toMillis());
            } catch (InterruptedException e) {
                return;
            }
        }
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
                } catch (RuntimeException e) {
                    NixLib.logger().log(Level.SEVERE, "Redis listener for " + wireChannel + " failed", e);
                }
            }
        };
        if (delivery != null) {
            delivery.execute(dispatch);
        } else if (NixLib.isBootstrapped()) {
            NixLib.get().scheduler().runGlobal(dispatch);
        } else {
            dispatch.run();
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

    private final class PubSub extends JedisPubSub {
        @Override
        public void onPSubscribe(String pattern, int subscribedChannels) {
            connected = true;
        }

        @Override
        public void onPMessage(String pattern, String channel, String message) {
            receive(channel, message);
        }
    }

    public static final class Builder {

        private final String prefix;
        private String host = "localhost";
        private int port = 6379;
        private String user;
        private String password;
        private int database;
        private boolean ssl;
        private Duration timeout = Duration.ofSeconds(5);
        private Duration reconnectDelay = Duration.ofSeconds(5);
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
            this.host = Objects.requireNonNull(host, "host");
            this.port = port;
            return this;
        }

        public Builder password(String password) {
            return credentials(null, password);
        }

        public Builder credentials(String user, String password) {
            this.user = user;
            this.password = password == null || password.isEmpty() ? null : password;
            return this;
        }

        public Builder database(int database) {
            this.database = database;
            return this;
        }

        public Builder ssl(boolean ssl) {
            this.ssl = ssl;
            return this;
        }

        public Builder timeout(Duration timeout) {
            this.timeout = timeout;
            return this;
        }

        public Builder reconnectDelay(Duration delay) {
            if (delay.isNegative() || delay.isZero()) {
                throw new IllegalArgumentException("reconnect delay must be positive");
            }
            this.reconnectDelay = delay;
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
