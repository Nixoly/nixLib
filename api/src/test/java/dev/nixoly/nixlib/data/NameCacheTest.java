package dev.nixoly.nixlib.data;

import com.sun.net.httpserver.HttpServer;
import dev.nixoly.nixlib.database.DatabaseType;
import dev.nixoly.nixlib.database.HikariDatabase;
import dev.nixoly.nixlib.database.JdbcDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class NameCacheTest {

    private static final UUID NOTCH = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");

    private HttpServer mojang;
    private final AtomicInteger requests = new AtomicInteger();
    private HikariDatabase db;

    @BeforeEach
    void start() throws IOException {
        mojang = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mojang.createContext("/profile/", exchange -> {
            requests.incrementAndGet();
            String name = exchange.getRequestURI().getPath().substring("/profile/".length());
            if (name.equalsIgnoreCase("notch")) {
                reply(exchange, 200, "{\"id\":\"069a79f444e94726a5befca90e38aaf5\",\"name\":\"Notch\"}");
            } else {
                reply(exchange, 204, "");
            }
        });
        mojang.createContext("/session/", exchange -> {
            requests.incrementAndGet();
            reply(exchange, 200, "{\n  \"id\" : \"069a79f444e94726a5befca90e38aaf5\",\n  \"name\" : \"Notch\",\n  \"properties\" : []\n}");
        });
        mojang.start();
        db = JdbcDatabase.builder(DatabaseType.H2)
                .jdbcUrl("jdbc:h2:mem:names" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1")
                .build();
    }

    @AfterEach
    void stop() {
        mojang.stop(0);
        db.close();
    }

    @Test
    void asksMojangOnceThenServesFromMemoryAndDatabase() throws Exception {
        NameCache first = cache();

        assertThat(first.id("notch").get(5, TimeUnit.SECONDS)).isEqualTo(NOTCH);
        assertThat(first.id("NOTCH").get(5, TimeUnit.SECONDS)).isEqualTo(NOTCH);
        assertThat(first.name(NOTCH).get(5, TimeUnit.SECONDS)).isEqualTo("Notch");
        assertThat(requests).hasValue(1);

        NameCache restarted = cache();
        assertThat(restarted.name(NOTCH).get(5, TimeUnit.SECONDS)).isEqualTo("Notch");
        assertThat(requests).hasValue(1);
    }

    @Test
    void unknownNamesAreRememberedAsMisses() throws Exception {
        NameCache cache = cache();

        assertThat(cache.id("nobody_here").get(5, TimeUnit.SECONDS)).isNull();
        assertThat(cache.id("nobody_here").get(5, TimeUnit.SECONDS)).isNull();
        assertThat(requests).hasValue(1);
    }

    @Test
    void joinsUpdateTheCacheWithoutNetwork() throws Exception {
        NameCache cache = cache();
        UUID id = UUID.randomUUID();

        cache.remember(id, "Steve");

        assertThat(cache.cachedId("steve")).isEqualTo(id);
        assertThat(cache.name(id).get(5, TimeUnit.SECONDS)).isEqualTo("Steve");
        assertThat(requests).hasValue(0);
    }

    @Test
    void tableIsCreatedOnceTheDatabaseIsBack() throws Exception {
        try (PersistentTimersTest.FlakyDatabase flaky = new PersistentTimersTest.FlakyDatabase()) {
            flaky.failing = "CREATE TABLE";
            NameCache cache = NameCache.builder().database(flaky, "names").mojang(false).executor(Runnable::run).build();
            assertThat(cache.id("Notch")).failsWithin(5, TimeUnit.SECONDS);
            assertThat(cache.name(NOTCH)).failsWithin(5, TimeUnit.SECONDS);

            flaky.failing = null;

            assertThat(cache.id("Notch").get(5, TimeUnit.SECONDS)).isNull();
            assertThat(cache.name(NOTCH).get(5, TimeUnit.SECONDS)).isNull();
        }
    }

    @Test
    void parsesUndashedIds() {
        assertThat(NameCache.undashed("069a79f444e94726a5befca90e38aaf5")).isEqualTo(NOTCH);
    }

    private NameCache cache() {
        String base = "http://127.0.0.1:" + mojang.getAddress().getPort();
        return NameCache.builder()
                .database(db, "names")
                .mojang(true)
                .executor(Runnable::run)
                .endpoints(base + "/profile/", base + "/session/")
                .build();
    }

    private static void reply(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    @Test
    void outagesAreNotRememberedAsMisses() throws Exception {
        mojang.removeContext("/profile/");
        mojang.createContext("/profile/", exchange -> {
            if (requests.incrementAndGet() == 1) {
                reply(exchange, 503, "");
            } else {
                reply(exchange, 200, "{\"id\":\"069a79f444e94726a5befca90e38aaf5\",\"name\":\"Notch\"}");
            }
        });
        NameCache cache = cache();

        assertThat(cache.id("Notch").get(5, TimeUnit.SECONDS)).isNull();
        assertThat(cache.id("Notch").get(5, TimeUnit.SECONDS)).isEqualTo(NOTCH);
    }

    @Test
    void impossibleNamesNeverReachMojang() throws Exception {
        assertThat(cache().id("../../x?y").get(5, TimeUnit.SECONDS)).isNull();
        assertThat(requests).hasValue(0);
    }
}
