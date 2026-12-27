package dev.nixoly.nixlib.proxy;

import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.JedisClientConfig;
import redis.clients.jedis.RedisClient;

import java.time.Duration;
import java.util.Objects;

final class RedisOptions {

    HostAndPort address = new HostAndPort("localhost", 6379);
    String user;
    String password;
    int database;
    boolean ssl;
    Duration timeout = Duration.ofSeconds(5);
    Duration reconnectDelay = Duration.ofSeconds(5);
    Duration maxReconnectDelay = Duration.ofSeconds(30);
    Duration keepAlive = Duration.ofSeconds(20);

    void credentials(String user, String password) {
        this.user = user == null || user.isBlank() ? null : user;
        this.password = password == null || password.isEmpty() ? null : password;
    }

    void timeout(Duration timeout) {
        this.timeout = positive(timeout, "timeout");
    }

    void reconnectDelay(Duration first, Duration max) {
        this.reconnectDelay = positive(first, "reconnect delay");
        this.maxReconnectDelay = max.compareTo(first) < 0 ? first : max;
    }

    void keepAlive(Duration interval) {
        this.keepAlive = positive(interval, "keep alive");
    }

    JedisClientConfig client(String name) {
        return DefaultJedisClientConfig.builder()
                .connectionTimeoutMillis((int) timeout.toMillis())
                .socketTimeoutMillis((int) timeout.toMillis())
                .blockingSocketTimeoutMillis((int) (keepAlive.toMillis() * 3L))
                .database(database)
                .user(user)
                .password(password)
                .ssl(ssl)
                .clientName(name)
                .serverDefaultProtocol()
                .build();
    }

    RedisClient open(JedisClientConfig config) {
        return RedisClient.builder().hostAndPort(address).clientConfig(config).build();
    }

    private static Duration positive(Duration value, String what) {
        Objects.requireNonNull(value, what);
        if (value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(what + " must be positive");
        }
        return value;
    }
}
