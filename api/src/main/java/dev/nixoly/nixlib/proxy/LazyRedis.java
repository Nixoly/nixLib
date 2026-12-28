package dev.nixoly.nixlib.proxy;

import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.JedisClientConfig;
import redis.clients.jedis.RedisClient;
import redis.clients.jedis.exceptions.JedisException;

final class LazyRedis implements AutoCloseable {

    private final HostAndPort address;
    private final JedisClientConfig config;
    private volatile RedisClient client;
    private volatile boolean closed;

    LazyRedis(HostAndPort address, JedisClientConfig config) {
        this.address = address;
        this.config = config;
    }

    RedisClient get() {
        RedisClient ready = client;
        return ready == null ? open() : ready;
    }

    @Override
    public void close() {
        closed = true;
        RedisClient ready = client;
        if (ready != null) {
            ready.close();
        }
    }

    private synchronized RedisClient open() {
        if (closed) {
            throw new JedisException("The Redis connection is closed");
        }
        if (client == null) {
            client = RedisClient.builder().hostAndPort(address).clientConfig(config).build();
            if (closed) {
                client.close();
            }
        }
        return client;
    }
}
