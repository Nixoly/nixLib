package dev.nixoly.nixlib.proxy;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.utils.LogThrottle;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.exceptions.JedisException;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.logging.Logger;

public final class RedisChannel implements AutoCloseable {

    private static final Duration STOP_WAIT = Duration.ofSeconds(2);
    private static final String WAKE_UP = new String();

    private final String channel;
    private final Consumer<String> handler;
    private final int maxPerSecond;
    private final LogThrottle log;
    private final BlockingQueue<String> outbox;
    private final LazyRedis publisher;
    private final RedisSubscriber subscriber;
    private final Thread sender;
    private volatile boolean running = true;
    private long windowStart = System.nanoTime();
    private int windowCount;

    private RedisChannel(Builder builder) {
        this.channel = builder.channel;
        this.handler = builder.handler;
        this.maxPerSecond = builder.maxPerSecond;
        this.log = new LogThrottle(builder.logger == null ? NixLib.logger() : builder.logger, Duration.ofMinutes(1));
        this.outbox = new ArrayBlockingQueue<>(builder.maxQueued);
        this.publisher = builder.options.lazy(builder.options.client(builder.clientName + "-publish"));
        this.subscriber = handler == null ? null : new RedisSubscriber(builder.clientName + "-redis-listen", builder.options,
                builder.options.client(builder.clientName + "-subscribe"), channel, false,
                (name, message) -> receive(message),
                reason -> log.warn("lost", "Lost the Redis connection to " + builder.options.address + " for channel "
                        + channel + ": " + reason + ". Reconnecting in the background."));
        this.sender = new Thread(this::sendLoop, builder.clientName + "-redis-send");
        sender.setDaemon(true);
    }

    public static Builder builder(String channel) {
        return new Builder(channel);
    }

    public String channel() {
        return channel;
    }

    public boolean connected() {
        return subscriber != null && subscriber.connected();
    }

    public int queued() {
        return outbox.size();
    }

    public boolean publish(String message) {
        Objects.requireNonNull(message, "message");
        if (!running) {
            return false;
        }
        if (outbox.offer(message)) {
            return true;
        }
        log.warn("full", "The Redis queue for channel " + channel + " is full; some messages were not sent.");
        return false;
    }

    @Override
    public void close() {
        if (!running) {
            return;
        }
        running = false;
        outbox.offer(WAKE_UP);
        if (subscriber != null) {
            subscriber.close();
        }
        if (Thread.currentThread() != sender) {
            try {
                sender.join(STOP_WAIT.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        long unsent = outbox.stream().filter(message -> message != WAKE_UP).count();
        outbox.clear();
        if (unsent > 0L) {
            log.warn("unsent", unsent + " messages for Redis channel " + channel + " were not sent before it closed.");
        }
        sender.interrupt();
        publisher.close();
    }

    private void start() {
        sender.start();
        if (subscriber != null) {
            subscriber.start();
        }
    }

    private void sendLoop() {
        while (running || !outbox.isEmpty()) {
            try {
                String message = outbox.take();
                if (message != WAKE_UP) {
                    publisher.get().publish(channel, message);
                }
            } catch (InterruptedException e) {
                return;
            } catch (JedisException e) {
                log.warn("send", "Could not publish to Redis channel " + channel + ": " + e.getMessage());
            }
        }
    }

    private void receive(String message) {
        if (!running || overLimit()) {
            return;
        }
        try {
            handler.accept(message);
        } catch (Throwable e) {
            log.warn("handler", "Handling a message from Redis channel " + channel + " failed: " + e);
        }
    }

    private boolean overLimit() {
        if (maxPerSecond <= 0) {
            return false;
        }
        long now = System.nanoTime();
        if (now - windowStart >= TimeUnit.SECONDS.toNanos(1L)) {
            windowStart = now;
            windowCount = 0;
        }
        return ++windowCount > maxPerSecond;
    }

    public static final class Builder {

        private final String channel;
        private final RedisOptions options = new RedisOptions();
        private String clientName = "nixlib";
        private int maxQueued = 256;
        private int maxPerSecond;
        private Consumer<String> handler;
        private Logger logger;

        private Builder(String channel) {
            if (channel == null || channel.isBlank()) {
                throw new IllegalArgumentException("channel must not be empty");
            }
            this.channel = channel;
            options.reconnectDelay = Duration.ofSeconds(1);
        }

        public Builder address(String host, int port) {
            options.address = new HostAndPort(Objects.requireNonNull(host, "host"), port);
            return this;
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

        public Builder reconnectDelay(Duration first, Duration max) {
            options.reconnectDelay(first, max);
            return this;
        }

        public Builder keepAlive(Duration interval) {
            options.keepAlive(interval);
            return this;
        }

        public Builder clientName(String name) {
            this.clientName = Objects.requireNonNull(name, "name");
            return this;
        }

        public Builder maxQueued(int messages) {
            if (messages < 1) {
                throw new IllegalArgumentException("maxQueued must be at least 1");
            }
            this.maxQueued = messages;
            return this;
        }

        public Builder maxReceivedPerSecond(int messages) {
            this.maxPerSecond = messages;
            return this;
        }

        public Builder onMessage(Consumer<String> handler) {
            this.handler = Objects.requireNonNull(handler, "handler");
            return this;
        }

        public Builder logger(Logger logger) {
            this.logger = logger;
            return this;
        }

        public RedisChannel connect() {
            RedisChannel channel = new RedisChannel(this);
            channel.start();
            return channel;
        }
    }
}
