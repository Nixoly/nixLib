package dev.nixoly.nixlib.utils;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebhookDispatcherTest {

    private record Call(String path, String body, long at) {
    }

    private record Canned(int status, String body, String... headers) {
    }

    private final List<Call> calls = new CopyOnWriteArrayList<>();
    private final Queue<Canned> replies = new ArrayDeque<>();
    private final List<String> warnings = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private WebhookDispatcher<String> dispatcher;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::answer);
        server.setExecutor(Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable);
            thread.setDaemon(true);
            return thread;
        }));
        server.start();
    }

    @AfterEach
    void stop() {
        if (dispatcher != null) {
            dispatcher.closeNow();
        }
        server.stop(0);
    }

    @Test
    void waitingMessagesShareOneRequest() {
        open(Duration.ofMillis(200));
        dispatcher.send("alerts", "first").join();
        CompletableFuture<Void> second = dispatcher.send("alerts", "second");
        CompletableFuture<Void> third = dispatcher.send("alerts", "third");
        CompletableFuture.allOf(second, third).join();

        assertThat(calls).hasSize(2);
        assertThat(calls.get(1).body()).contains("second\\nthird");
        assertThat(calls.get(1).at() - calls.get(0).at()).isGreaterThanOrEqualTo(150L);
    }

    @Test
    void moreThanTenEmbedsAreSplit() {
        dispatcher = builder(Duration.ofMillis(100), value -> DiscordWebhook.message()
                .embed(DiscordWebhook.embed().title(value))).build();
        dispatcher.send("alerts", "warmup").join();
        CompletableFuture<?>[] sent = new CompletableFuture<?>[12];
        for (int i = 0; i < sent.length; i++) {
            sent[i] = dispatcher.send("alerts", "e" + i);
        }
        CompletableFuture.allOf(sent).join();

        assertThat(calls).extracting(call -> call.body().split("\"title\"").length - 1).containsExactly(1, 10, 2);
    }

    @Test
    void globalLimitPausesEveryRoute() {
        replies.add(new Canned(429, "{\"retry_after\":0.4,\"global\":true}"));
        open(Duration.ZERO);
        CompletableFuture<Void> limited = dispatcher.send("alerts", "a");
        await(1);
        long limitedAt = calls.get(0).at();
        CompletableFuture<Void> other = dispatcher.send("bans", "b");
        CompletableFuture.allOf(limited, other).join();

        assertThat(calls).hasSize(3);
        assertThat(calls.get(1).at() - limitedAt).isGreaterThanOrEqualTo(350L);
        assertThat(calls.get(2).at() - limitedAt).isGreaterThanOrEqualTo(350L);
    }

    @Test
    void exhaustedBucketDelaysTheNextRequest() {
        replies.add(new Canned(204, "", "X-RateLimit-Remaining", "0", "X-RateLimit-Reset-After", "0.3"));
        open(Duration.ZERO);
        dispatcher.send("alerts", "a").join();
        dispatcher.send("alerts", "b").join();

        assertThat(calls.get(1).at() - calls.get(0).at()).isGreaterThanOrEqualTo(250L);
    }

    @Test
    void serverErrorsAreRetriedAndRejectionsAreNot() {
        replies.add(new Canned(502, ""));
        replies.add(new Canned(204, ""));
        replies.add(new Canned(404, "Unknown Webhook"));
        open(Duration.ZERO);

        dispatcher.send("alerts", "a").join();
        assertThatThrownBy(() -> dispatcher.send("alerts", "b").join()).hasMessageContaining("HTTP 404");

        assertThat(calls).hasSize(3);
    }

    @Test
    void disabledRoutesAndBrokenRenderersFailOnlyTheirOwnMessages() {
        dispatcher = WebhookDispatcher.<String>builder("test-webhook", name -> name.equals("off") ? null : route(name, value -> {
            if (value.equals("broken")) {
                throw new IllegalStateException("no template");
            }
            return DiscordWebhook.message().content(value);
        })).minInterval(Duration.ZERO).build();

        assertThatThrownBy(() -> dispatcher.send("off", "x").join()).hasStackTraceContaining("is off");
        assertThatThrownBy(() -> dispatcher.send("alerts", "broken").join()).hasRootCauseMessage("no template");
        dispatcher.send("alerts", "fine").join();

        assertThat(calls).hasSize(1);
    }

    @Test
    void fullQueueRefusesNewMessages() throws InterruptedException {
        CountDownLatch rendering = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        dispatcher = WebhookDispatcher.<String>builder("test-webhook", name -> route(name, value -> {
            rendering.countDown();
            awaitLatch(release);
            return DiscordWebhook.message().content(value);
        })).maxQueued(2).build();
        CompletableFuture<Void> first = dispatcher.send("alerts", "a");
        assertThat(rendering.await(5, TimeUnit.SECONDS)).isTrue();
        dispatcher.send("alerts", "b");

        assertThat(dispatcher.send("alerts", "c")).isCompletedExceptionally();
        assertThat(dispatcher.queued("alerts")).isEqualTo(2);
        release.countDown();
        first.join();
    }

    @Test
    void closingDuringALongLimitReturnsWithinTheTimeout() {
        replies.add(new Canned(429, "{\"retry_after\":60}"));
        open(Duration.ZERO);
        CompletableFuture<Void> stuck = dispatcher.send("alerts", "a");
        await(1);
        long started = System.nanoTime();

        assertThat(dispatcher.close(Duration.ofMillis(200))).isFalse();

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
        assertThat(stuck).failsWithin(Duration.ofSeconds(2));
        assertThat(dispatcher.send("alerts", "late")).isCompletedExceptionally();
    }

    @Test
    void badUrlIsReportedWithoutItsToken() {
        dispatcher = WebhookDispatcher.<String>builder("test-webhook", name -> new WebhookDispatcher.Route<>(
                name.equals("space") ? "https://discord.com/api/webhooks/1/s3cret " : "discord.com/api/webhooks/1/s3cret",
                value -> DiscordWebhook.message().content(value))).logger(capture()).build();

        for (String route : List.of("space", "scheme")) {
            assertThatThrownBy(() -> dispatcher.send(route, "x").join()).hasStackTraceContaining("webhook url is not valid")
                    .satisfies(error -> assertThat(error).hasStackTraceContaining("url").matches(e -> !trace(e).contains("s3cret")));
        }
        assertThat(warnings).hasSize(2).allMatch(line -> line.contains("webhook url is not valid") && !line.contains("s3cret"));
    }

    @Test
    void errorInARendererDoesNotStopTheQueue() {
        dispatcher = builder(Duration.ZERO, value -> {
            if (value.equals("broken")) {
                throw new NoClassDefFoundError("gone/after/a/reload");
            }
            return DiscordWebhook.message().content(value);
        }).build();

        CompletableFuture<Void> broken = dispatcher.send("alerts", "broken");
        CompletableFuture<Void> fine = dispatcher.send("alerts", "fine");

        assertThat(fine).succeedsWithin(Duration.ofSeconds(5));
        assertThat(broken).isCompletedExceptionally();
    }

    @Test
    void closingSendsTheRestWithoutTheInterval() {
        dispatcher = builder(Duration.ofSeconds(30), value -> DiscordWebhook.message()
                .embed(DiscordWebhook.embed().title(value))).build();
        dispatcher.send("alerts", "first").join();
        for (int i = 0; i < 25; i++) {
            dispatcher.send("alerts", "e" + i);
        }

        assertThat(dispatcher.close(Duration.ofSeconds(5))).isTrue();
        assertThat(calls).extracting(call -> call.body().split("\"title\"").length - 1).containsExactly(1, 10, 10, 5);
    }

    @Test
    void messagesLeftOnCloseAreReported() {
        replies.add(new Canned(429, "{\"retry_after\":60}"));
        dispatcher = builder(Duration.ZERO, value -> DiscordWebhook.message().content(value)).logger(capture()).build();
        dispatcher.send("alerts", "a");
        await(1);
        dispatcher.send("alerts", "b");

        dispatcher.close(Duration.ofMillis(200));

        assertThat(warnings).contains("2 Discord webhook message(s) were not sent before closing.");
    }

    private Logger capture() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                warnings.add(record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return logger;
    }

    private static String trace(Throwable error) {
        StringWriter out = new StringWriter();
        error.printStackTrace(new PrintWriter(out));
        return out.toString();
    }

    private void open(Duration interval) {
        dispatcher = builder(interval, value -> DiscordWebhook.message().content(value)).build();
    }

    private WebhookDispatcher.Builder<String> builder(Duration interval, Function<String, DiscordWebhook.Message> renderer) {
        return WebhookDispatcher.<String>builder("test-webhook", name -> route(name, renderer))
                .minInterval(interval)
                .firstRetry(Duration.ofMillis(20));
    }

    private WebhookDispatcher.Route<String> route(String name, Function<String, DiscordWebhook.Message> renderer) {
        return new WebhookDispatcher.Route<>("http://127.0.0.1:" + server.getAddress().getPort() + "/" + name, renderer);
    }

    private void await(int count) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (calls.size() < count && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertThat(calls).hasSizeGreaterThanOrEqualTo(count);
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void answer(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Canned reply;
        synchronized (replies) {
            reply = replies.poll();
            calls.add(new Call(exchange.getRequestURI().getPath(), body, System.nanoTime() / 1_000_000L));
        }
        if (reply == null) {
            reply = new Canned(204, "");
        }
        for (int i = 0; i < reply.headers().length; i += 2) {
            exchange.getResponseHeaders().set(reply.headers()[i], reply.headers()[i + 1]);
        }
        byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(reply.status(), bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            exchange.getResponseBody().write(bytes);
        }
        exchange.close();
    }
}
