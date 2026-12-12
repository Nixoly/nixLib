package dev.nixoly.nixlib.version;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UpdateCheckerTest {

    private HttpServer server;
    private String base;
    private final AtomicReference<String> agent = new AtomicReference<>();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        reply("/repos/Nixoly/nixLib/releases/latest",
                "{\"html_url\":\"https://github.com/Nixoly/nixLib/releases/tag/2.1.0\",\"tag_name\":\"2.1.0\",\"name\":\"x\"}");
        reply("/v2/project/shop/version", "[{\"version_number\":\"1.4.2\"},{\"version_number\":\"1.4.1\"}]");
        reply("/legacy/update.php", "3.0.0\n");
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void readsLatestGithubRelease() {
        UpdateChecker checker = UpdateChecker.github("nixLib", "2.0.0", "Nixoly/nixLib").apiBase(base)
                .executor(Runnable::run).logToConsole(false).build();

        UpdateChecker.Result result = checker.check().join();

        assertThat(result.newer()).isTrue();
        assertThat(result.latest()).isEqualTo("2.1.0");
        assertThat(result.url()).isEqualTo("https://github.com/Nixoly/nixLib/releases/tag/2.1.0");
        assertThat(checker.last()).isSameAs(result);
        assertThat(agent.get()).isEqualTo("nixLib/2.0.0");
    }

    @Test
    void sameOrOlderVersionIsNotAnUpdate() {
        UpdateChecker modrinth = UpdateChecker.modrinth("Shop", "1.4.2", "shop").apiBase(base)
                .executor(Runnable::run).logToConsole(false).build();
        UpdateChecker spigot = UpdateChecker.spigot("Shop", "3.1.0-SNAPSHOT", 1234).apiBase(base)
                .executor(Runnable::run).logToConsole(false).build();

        assertThat(modrinth.check().join().newer()).isFalse();
        assertThat(spigot.check().join().latest()).isEqualTo("3.0.0");
        assertThat(spigot.last().newer()).isFalse();
    }

    @Test
    void failedRequestsFailTheFuture() {
        UpdateChecker missing = UpdateChecker.github("x", "1.0.0", "nobody/nothing").apiBase(base)
                .executor(Runnable::run).logToConsole(false).build();

        assertThatThrownBy(() -> missing.check().join()).hasMessageContaining("HTTP 404");
        assertThatThrownBy(() -> UpdateChecker.github("x", "1", "a/b").checkEvery(java.time.Duration.ofMinutes(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private void reply(String path, String body) {
        server.createContext(path, exchange -> {
            agent.set(exchange.getRequestHeaders().getFirst("User-Agent"));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
    }
}
