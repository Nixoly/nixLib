package dev.nixoly.nixlib.utils;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DiscordWebhookTest {

    private HttpServer server;
    private String url;
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final AtomicInteger rateLimitsLeft = new AtomicInteger();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (rateLimitsLeft.getAndDecrement() > 0) {
                byte[] reply = "{\"message\":\"You are being rate limited.\",\"retry_after\":0.05,\"global\":false}"
                        .getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(429, reply.length);
                exchange.getResponseBody().write(reply);
            } else {
                bodies.add(body);
                exchange.sendResponseHeaders(204, -1);
            }
            exchange.close();
        });
        server.start();
        url = "http://127.0.0.1:" + server.getAddress().getPort() + "/hook";
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void sendsEscapedJsonInOrder() {
        try (DiscordWebhook hook = DiscordWebhook.builder(url).username("Server").build()) {
            hook.send("first \"quoted\"\nline");
            hook.send(DiscordWebhook.message().content("second").embed(DiscordWebhook.embed().title("Ban").color(0xFF0000)
                    .field("Player", "Steve", true).timestamp(Instant.parse("2026-01-02T03:04:05Z")))).join();
        }

        assertThat(bodies).hasSize(2);
        assertThat(bodies.get(0)).isEqualTo("{\"content\":\"first \\\"quoted\\\"\\nline\",\"username\":\"Server\","
                + "\"allowed_mentions\":{\"parse\":[]}}");
        assertThat(bodies.get(1)).contains("\"embeds\":[{\"title\":\"Ban\",\"color\":16711680,"
                + "\"timestamp\":\"2026-01-02T03:04:05Z\",\"fields\":[{\"name\":\"Player\",\"value\":\"Steve\",\"inline\":true}]}]");
    }

    @Test
    void waitsOutRateLimits() {
        rateLimitsLeft.set(2);
        try (DiscordWebhook hook = DiscordWebhook.builder(url).build()) {
            hook.send("after the limit").join();
        }

        assertThat(bodies).hasSize(1);
    }

    @Test
    void givesUpAfterRetriesAndRejectsEmptyMessages() {
        rateLimitsLeft.set(5);
        try (DiscordWebhook hook = DiscordWebhook.builder(url).maxRetries(1).build()) {
            assertThatThrownBy(() -> hook.send("never").join()).hasMessageContaining("HTTP 429");
            assertThatThrownBy(() -> hook.send(DiscordWebhook.message())).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void longTextsAreCutToDiscordLimits() {
        try (DiscordWebhook hook = DiscordWebhook.builder(url).build()) {
            hook.send(DiscordWebhook.message().embed(DiscordWebhook.embed().title("t".repeat(300))
                    .author("Console", "https://example.com", "https://example.com/i.png")
                    .field(null, "v".repeat(2000), false))).join();
            hook.send(DiscordWebhook.rawMessage("{\"content\":\"as is\"}")).join();
        }

        assertThat(bodies.get(0)).contains("\"title\":\"" + "t".repeat(253) + "...\"")
                .contains("\"value\":\"" + "v".repeat(1021) + "...\"")
                .contains("\"author\":{\"name\":\"Console\",\"url\":\"https://example.com\",\"icon_url\":\"https://example.com/i.png\"}");
        assertThat(bodies.get(1)).isEqualTo("{\"content\":\"as is\"}");
    }

    @Test
    void controlCharactersAreEscaped() {
        String json = DiscordWebhook.message().content("a" + (char) 1 + (char) 31 + "\"b").json(null, null);

        assertThat(json).contains("a\\u0001\\u001f\\\"b");
    }
}
