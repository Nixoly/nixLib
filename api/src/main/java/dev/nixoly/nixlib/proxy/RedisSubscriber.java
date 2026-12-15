package dev.nixoly.nixlib.proxy;

import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisClientConfig;
import redis.clients.jedis.JedisPubSub;
import redis.clients.jedis.exceptions.JedisException;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

final class RedisSubscriber implements AutoCloseable {

    private static final Duration STOP_WAIT = Duration.ofSeconds(2);

    private final HostAndPort address;
    private final JedisClientConfig config;
    private final String channel;
    private final boolean pattern;
    private final long firstDelayMs;
    private final long maxDelayMs;
    private final long keepAliveMs;
    private final BiConsumer<String, String> sink;
    private final Consumer<String> onLost;
    private final PubSub pubSub = new PubSub();
    private final Thread listener;
    private final Thread pinger;
    private volatile Jedis connection;
    private volatile boolean running = true;
    private volatile boolean connected;

    RedisSubscriber(String name, RedisOptions options, JedisClientConfig config, String channel, boolean pattern,
                    BiConsumer<String, String> sink, Consumer<String> onLost) {
        this.address = options.address;
        this.config = config;
        this.channel = channel;
        this.pattern = pattern;
        this.firstDelayMs = options.reconnectDelay.toMillis();
        this.maxDelayMs = options.maxReconnectDelay.toMillis();
        this.keepAliveMs = options.keepAlive.toMillis();
        this.sink = sink;
        this.onLost = onLost;
        this.listener = daemon(name, this::listenLoop);
        this.pinger = daemon(name + "-ping", this::pingLoop);
    }

    void start() {
        listener.start();
        pinger.start();
    }

    boolean connected() {
        return connected;
    }

    @Override
    public void close() {
        running = false;
        pinger.interrupt();
        listener.interrupt();
        Jedis open = connection;
        if (open != null) {
            try {
                open.disconnect();
            } catch (JedisException alreadyGone) {
                connected = false;
            }
        }
        if (Thread.currentThread() == listener) {
            return;
        }
        try {
            listener.join(STOP_WAIT.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void listenLoop() {
        long delay = firstDelayMs;
        while (running) {
            long openedAt = System.nanoTime();
            String reason = "connection closed";
            try (Jedis jedis = new Jedis(address, config)) {
                connection = jedis;
                if (!running) {
                    return;
                }
                if (pattern) {
                    jedis.psubscribe(pubSub, channel);
                } else {
                    jedis.subscribe(pubSub, channel);
                }
            } catch (RuntimeException e) {
                reason = String.valueOf(e.getMessage());
            } finally {
                connected = false;
                connection = null;
            }
            if (!running) {
                return;
            }
            onLost.accept(reason);
            if (TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - openedAt) > maxDelayMs) {
                delay = firstDelayMs;
            }
            try {
                Thread.sleep(delay);
            } catch (InterruptedException e) {
                return;
            }
            delay = Math.min(maxDelayMs, delay * 2L);
        }
    }

    private void pingLoop() {
        while (running) {
            try {
                Thread.sleep(keepAliveMs);
            } catch (InterruptedException e) {
                return;
            }
            if (connected) {
                try {
                    pubSub.ping();
                } catch (JedisException e) {
                    connected = false;
                }
            }
        }
    }

    private static Thread daemon(String name, Runnable body) {
        Thread thread = new Thread(body, name);
        thread.setDaemon(true);
        return thread;
    }

    private final class PubSub extends JedisPubSub {

        @Override
        public void onSubscribe(String name, int subscribedChannels) {
            connected = true;
        }

        @Override
        public void onPSubscribe(String name, int subscribedChannels) {
            connected = true;
        }

        @Override
        public void onMessage(String name, String message) {
            sink.accept(name, message);
        }

        @Override
        public void onPMessage(String matched, String name, String message) {
            sink.accept(name, message);
        }
    }
}
