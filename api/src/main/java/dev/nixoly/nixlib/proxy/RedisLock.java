package dev.nixoly.nixlib.proxy;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.data.DataLock;
import dev.nixoly.nixlib.utils.LogThrottle;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.JedisClientConfig;
import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.exceptions.JedisException;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public final class RedisLock implements DataLock, AutoCloseable {

    private static final String ACQUIRE = "local owner = redis.call('get', KEYS[1]) "
            + "if owner == ARGV[1] then return redis.call('pexpire', KEYS[1], ARGV[2]) end "
            + "if owner then return 0 end "
            + "redis.call('set', KEYS[1], ARGV[1], 'PX', ARGV[2]) return 1";
    private static final String RELEASE = "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end";
    private static final String RENEW = "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('pexpire', KEYS[1], ARGV[2]) else return 0 end";

    private final String prefix;
    private final String token = UUID.randomUUID().toString();
    private final long ttlMillis;
    private final long trustNanos;
    private final JedisPooled pool;
    private final RedisSubscriber requests;
    private final ScheduledExecutorService renewer;
    private final LogThrottle log = new LogThrottle(NixLib.logger(), Duration.ofMinutes(1));
    private final Map<UUID, Long> held = new ConcurrentHashMap<>();
    private volatile Consumer<UUID> handOver = id -> {
    };

    private RedisLock(Builder builder) {
        this.prefix = builder.prefix + ":lock:";
        this.ttlMillis = builder.ttl.toMillis();
        this.trustNanos = TimeUnit.MILLISECONDS.toNanos(ttlMillis) / 5 * 4;
        RedisOptions options = builder.options;
        JedisClientConfig client = options.client(builder.prefix + "-lock");
        this.pool = new JedisPooled(options.address, client);
        this.requests = new RedisSubscriber(builder.prefix + "-redis-lock", options, client, prefix + "wanted", false,
                (channel, id) -> wanted(id),
                reason -> log.warn("lost", "Redis lock lost its connection to " + options.address + ", reconnecting: " + reason));
        this.renewer = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, builder.prefix + "-redis-lock-renew");
            thread.setDaemon(true);
            return thread;
        });
        requests.start();
        renewer.scheduleWithFixedDelay(this::renewAll, ttlMillis / 3, ttlMillis / 3, TimeUnit.MILLISECONDS);
    }

    public static Builder builder(String prefix) {
        return new Builder(prefix);
    }

    @Override
    public boolean tryAcquire(UUID id) {
        if (held(id)) {
            return true;
        }
        return held.compute(id, (key, before) -> {
            long askedAt = System.nanoTime();
            Object acquired = pool.eval(ACQUIRE, List.of(prefix + id), List.of(token, Long.toString(ttlMillis)));
            return Long.valueOf(1L).equals(acquired) ? askedAt : null;
        }) != null;
    }

    @Override
    public boolean held(UUID id) {
        Long renewedAt = held.get(id);
        return renewedAt != null && System.nanoTime() - renewedAt < trustNanos;
    }

    @Override
    public void release(UUID id) {
        held.computeIfPresent(id, (key, renewedAt) -> {
            try {
                pool.eval(RELEASE, List.of(prefix + id), List.of(token));
            } catch (JedisException e) {
                log.warn("release", "Could not release a Redis lock, it expires in " + ttlMillis + " ms: " + e.getMessage());
            }
            return null;
        });
    }

    @Override
    public void request(UUID id) {
        pool.publish(prefix + "wanted", id.toString());
    }

    @Override
    public void onRequest(Consumer<UUID> handOver) {
        this.handOver = Objects.requireNonNull(handOver, "handOver");
    }

    public boolean connected() {
        return requests.connected();
    }

    @Override
    public void close() {
        renewer.shutdownNow();
        requests.close();
        List.copyOf(held.keySet()).forEach(this::release);
        pool.close();
    }

    private void wanted(String message) {
        UUID id;
        try {
            id = UUID.fromString(message);
        } catch (IllegalArgumentException notAnId) {
            return;
        }
        if (held.containsKey(id)) {
            handOver.accept(id);
        }
    }

    private void renewAll() {
        for (Map.Entry<UUID, Long> entry : held.entrySet()) {
            UUID id = entry.getKey();
            Long before = entry.getValue();
            long askedAt = System.nanoTime();
            try {
                Object renewed = pool.eval(RENEW, List.of(prefix + id), List.of(token, Long.toString(ttlMillis)));
                if (Long.valueOf(1L).equals(renewed)) {
                    held.replace(id, before, askedAt);
                } else if (held.remove(id, before)) {
                    log.warn("expired", "The Redis lock for " + id + " expired and was lost");
                }
            } catch (JedisException e) {
                log.warn("renew", "Could not renew Redis locks: " + e.getMessage());
                return;
            }
        }
    }

    public static final class Builder {

        private final String prefix;
        private final RedisOptions options = new RedisOptions();
        private Duration ttl = Duration.ofSeconds(30);

        private Builder(String prefix) {
            if (prefix == null || !prefix.matches("[a-zA-Z0-9_.:-]+")) {
                throw new IllegalArgumentException("lock prefix must be [a-zA-Z0-9_.:-]+, got " + prefix);
            }
            this.prefix = prefix;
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

        public Builder expiry(Duration ttl) {
            if (ttl.toMillis() < 300L) {
                throw new IllegalArgumentException("expiry must be at least 300 ms, got " + ttl);
            }
            this.ttl = ttl;
            return this;
        }

        public RedisLock connect() {
            return new RedisLock(this);
        }
    }
}
