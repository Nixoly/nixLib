package dev.nixoly.nixlib.utils;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalDouble;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class WebhookDispatcher<T> implements AutoCloseable {

    private static final Pattern RETRY_AFTER = Pattern.compile("\"retry_after\"\\s*:\\s*([0-9.]+)");
    private static final Pattern GLOBAL = Pattern.compile("\"global\"\\s*:\\s*true");
    private static final long MIN_LIMIT_MS = 50L;
    private static final long MAX_LIMIT_MS = 600_000L;
    private static final int MAX_DETAIL = 200;

    public record Route<T>(String url, Function<? super T, DiscordWebhook.Message> renderer) {
        public Route {
            Objects.requireNonNull(url, "url");
            Objects.requireNonNull(renderer, "renderer");
        }
    }

    private final Function<String, Route<T>> routes;
    private final String username;
    private final String avatarUrl;
    private final String userAgent;
    private final int maxQueued;
    private final int maxRetries;
    private final int maxLimitRetries;
    private final boolean batching;
    private final long minIntervalMs;
    private final long firstRetryMs;
    private final Duration readTimeout;
    private final LogThrottle warnings;
    private final HttpClient http;
    private final Map<String, Lane<T>> lanes = new ConcurrentHashMap<>();
    private final Semaphore wake = new Semaphore(0);
    private final Thread worker;
    private long globalPauseUntil = Long.MIN_VALUE;
    private volatile boolean closing;
    private volatile boolean stopped;

    private WebhookDispatcher(Builder<T> builder) {
        this.routes = builder.routes;
        this.username = builder.username;
        this.avatarUrl = builder.avatarUrl;
        this.userAgent = builder.userAgent;
        this.maxQueued = builder.maxQueued;
        this.maxRetries = builder.maxRetries;
        this.maxLimitRetries = builder.maxLimitRetries;
        this.batching = builder.batching;
        this.minIntervalMs = builder.minInterval.toMillis();
        this.firstRetryMs = Math.max(1L, builder.firstRetry.toMillis());
        this.readTimeout = builder.readTimeout;
        this.warnings = builder.logger == null ? null : new LogThrottle(builder.logger, Duration.ofMinutes(1));
        this.http = HttpClient.newBuilder().connectTimeout(builder.connectTimeout).build();
        this.worker = new Thread(this::run, builder.name);
        worker.setDaemon(true);
        worker.start();
    }

    public static <T> Builder<T> builder(String name, Function<String, Route<T>> routes) {
        return new Builder<>(name, routes);
    }

    public CompletableFuture<Void> send(String route, T value) {
        Objects.requireNonNull(route, "route");
        Objects.requireNonNull(value, "value");
        Lane<T> lane = lanes.computeIfAbsent(route, Lane::new);
        Item<T> item = new Item<>(value, new CompletableFuture<>());
        synchronized (lanes) {
            if (closing) {
                return CompletableFuture.failedFuture(new IllegalStateException("webhook dispatcher is closed"));
            }
            if (lane.size() >= maxQueued) {
                warn("full:" + route, "The '" + route + "' Discord webhook queue is full; some messages were skipped.");
                return CompletableFuture.failedFuture(new IllegalStateException("webhook queue is full (" + maxQueued + ")"));
            }
            lane.add(item);
        }
        wake.release();
        return item.done();
    }

    public int queued(String route) {
        Lane<T> lane = lanes.get(route);
        return lane == null ? 0 : lane.size();
    }

    public int queued() {
        int total = 0;
        for (Lane<T> lane : lanes.values()) {
            total += lane.size();
        }
        return total;
    }

    public boolean close(Duration timeout) {
        synchronized (lanes) {
            closing = true;
        }
        wake.release();
        if (Thread.currentThread() == worker) {
            stopped = true;
            abandon();
            return false;
        }
        try {
            if (!timeout.isZero() && !timeout.isNegative()) {
                worker.join(Math.max(1L, timeout.toMillis()));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        boolean drained = !worker.isAlive();
        stopped = true;
        worker.interrupt();
        abandon();
        return drained;
    }

    public void closeNow() {
        close(Duration.ZERO);
    }

    @Override
    public void close() {
        close(Duration.ofSeconds(5));
    }

    private void abandon() {
        int left = 0;
        for (Lane<T> lane : lanes.values()) {
            for (Item<T> item : lane.drain()) {
                item.done().completeExceptionally(new CancellationException("webhook dispatcher closed"));
                left++;
            }
        }
        if (left > 0) {
            warn("closed", left + " Discord webhook message(s) were not sent before closing.");
        }
    }

    private void run() {
        try {
            loop();
        } finally {
            if (stopped) {
                abandon();
            }
        }
    }

    private void loop() {
        while (!stopped) {
            boolean lastPass = closing;
            long next = Long.MAX_VALUE;
            for (Lane<T> lane : lanes.values()) {
                next = Math.min(next, step(lane));
            }
            if (stopped || (next == Long.MAX_VALUE && lastPass)) {
                return;
            }
            try {
                if (next == Long.MAX_VALUE) {
                    wake.acquire();
                } else if (next > now()) {
                    wake.tryAcquire(next - now(), TimeUnit.MILLISECONDS);
                }
                wake.drainPermits();
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private long step(Lane<T> lane) {
        try {
            return advance(lane);
        } catch (Throwable error) {
            warn("broken:" + lane.name, "Could not prepare the '" + lane.name + "' Discord webhook: " + error);
            lane.notBefore = now() + firstRetryMs;
            return lane.notBefore;
        }
    }

    private long advance(Lane<T> lane) {
        if (stopped || lane.idle()) {
            return Long.MAX_VALUE;
        }
        long ready = readyAt(lane);
        if (ready > now()) {
            return ready;
        }
        if (lane.inFlight == null) {
            lane.inFlight = nextBatch(lane);
        }
        if (lane.inFlight != null) {
            deliver(lane);
        }
        return lane.idle() ? Long.MAX_VALUE : readyAt(lane);
    }

    private long readyAt(Lane<T> lane) {
        long ready = Math.max(lane.notBefore, globalPauseUntil);
        return closing ? ready : Math.max(ready, lane.spacedUntil);
    }

    private Batch<T> nextBatch(Lane<T> lane) {
        Route<T> route = routes.apply(lane.name);
        if (route == null) {
            for (Item<T> item : lane.drain()) {
                item.done().completeExceptionally(new CancellationException("webhook route '" + lane.name + "' is off"));
            }
            return null;
        }
        List<Item<T>> items = new ArrayList<>();
        DiscordWebhook.Message merged = null;
        Item<T> item;
        while ((item = lane.peek()) != null) {
            DiscordWebhook.Message message;
            try {
                message = route.renderer().apply(item.value());
            } catch (Throwable error) {
                warn("render:" + lane.name, "Could not build a message for the '" + lane.name + "' Discord webhook: " + error);
                lane.take(item);
                item.done().completeExceptionally(error);
                continue;
            }
            if (message == null || message.isEmpty()) {
                lane.take(item);
                item.done().complete(null);
                continue;
            }
            if (merged != null && !merged.accepts(message)) {
                break;
            }
            if (!lane.take(item)) {
                break;
            }
            merged = merged == null ? message : merged.merge(message);
            items.add(item);
            lane.reserve();
            if (!batching) {
                break;
            }
        }
        if (merged == null) {
            return null;
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(route.url()))
                    .timeout(readTimeout)
                    .header("Content-Type", "application/json")
                    .header("User-Agent", userAgent)
                    .POST(HttpRequest.BodyPublishers.ofString(merged.json(username, avatarUrl)))
                    .build();
            return new Batch<>(request, items);
        } catch (IllegalArgumentException badUrl) {
            warn("rejected:" + lane.name, "The '" + lane.name + "' Discord webhook url is not valid.");
            lane.finish(items, now(), new IllegalArgumentException("webhook url is not valid"));
            return null;
        }
    }

    private void deliver(Lane<T> lane) {
        Batch<T> batch = lane.inFlight;
        Reply reply;
        try {
            reply = Reply.of(http.send(batch.request(), HttpResponse.BodyHandlers.ofString()));
        } catch (IOException e) {
            reply = Reply.unreachable(e);
        } catch (InterruptedException e) {
            stopped = true;
            return;
        }
        long now = now();
        if (reply.ok()) {
            lane.spacedUntil = now + minIntervalMs;
            lane.finish(batch.items(), reply.remaining() == 0D && reply.resetAfterMs() > 0L ? now + reply.resetAfterMs() : now, null);
            return;
        }
        if (reply.status() == 429) {
            long wait = Math.min(MAX_LIMIT_MS, Math.max(MIN_LIMIT_MS, reply.retryAfterMs()));
            if (reply.global()) {
                globalPauseUntil = Math.max(globalPauseUntil, now + wait);
            }
            if (++lane.limited > maxLimitRetries) {
                warn("dropped:" + lane.name, "Discord kept rate limiting the '" + lane.name + "' webhook; skipped "
                        + batch.items().size() + " message(s).");
                lane.finish(batch.items(), now + wait, reply.failure());
                return;
            }
            lane.notBefore = now + wait;
            warn("limited:" + lane.name, "Discord is rate limiting the '" + lane.name + "' webhook"
                    + (reply.global() ? " for every route" : "") + "; waiting " + wait + " ms.");
            return;
        }
        if (reply.retryable()) {
            if (++lane.attempts > maxRetries) {
                warn("failed:" + lane.name, "Could not reach the '" + lane.name + "' Discord webhook after " + maxRetries
                        + " retries (" + reply.describe() + "); skipped " + batch.items().size() + " message(s).");
                lane.spacedUntil = now + minIntervalMs;
                lane.finish(batch.items(), now, reply.failure());
                return;
            }
            lane.notBefore = now + (firstRetryMs << Math.min(20, lane.attempts - 1));
            return;
        }
        warn("rejected:" + lane.name, "Discord rejected the '" + lane.name + "' webhook (" + reply.describe()
                + "). Check its url and embed settings.");
        lane.spacedUntil = now + minIntervalMs;
        lane.finish(batch.items(), now, reply.failure());
    }

    private void warn(String key, String message) {
        if (warnings != null) {
            warnings.warn(key, message);
        }
    }

    private static long now() {
        return System.nanoTime() / 1_000_000L;
    }

    private record Item<T>(T value, CompletableFuture<Void> done) {
    }

    private record Batch<T>(HttpRequest request, List<Item<T>> items) {
    }

    private record Reply(int status, double remaining, long resetAfterMs, long retryAfterMs, boolean global,
                         String body, IOException error) {

        static Reply of(HttpResponse<String> response) {
            HttpHeaders headers = response.headers();
            String body = response.body();
            long reset = millis(header(headers, "X-RateLimit-Reset-After"));
            long retry = 0L;
            boolean global = false;
            if (response.statusCode() == 429) {
                Matcher matcher = RETRY_AFTER.matcher(body);
                retry = millis(matcher.find() ? number(matcher.group(1)) : OptionalDouble.empty());
                if (retry < 0L) {
                    retry = reset;
                }
                if (retry < 0L) {
                    retry = millis(header(headers, "Retry-After"));
                }
                if (retry < 0L) {
                    retry = 1_000L;
                }
                global = "true".equalsIgnoreCase(headers.firstValue("X-RateLimit-Global").orElse(""))
                        || "global".equalsIgnoreCase(headers.firstValue("X-RateLimit-Scope").orElse(""))
                        || GLOBAL.matcher(body).find();
            }
            return new Reply(response.statusCode(), header(headers, "X-RateLimit-Remaining").orElse(-1D), reset, retry,
                    global, body, null);
        }

        static Reply unreachable(IOException error) {
            return new Reply(-1, -1D, -1L, 0L, false, String.valueOf(error.getMessage()), error);
        }

        boolean ok() {
            return status >= 200 && status < 300;
        }

        boolean retryable() {
            return error != null || status >= 500;
        }

        String describe() {
            String detail = StringUtils.truncate(body.replace('\n', ' ').trim(), MAX_DETAIL, "...");
            String what = error != null ? "network error" : "HTTP " + status;
            return detail.isEmpty() ? what : what + ": " + detail;
        }

        IOException failure() {
            return error != null ? error : new IOException("webhook answered HTTP " + status + ": " + body);
        }

        private static OptionalDouble header(HttpHeaders headers, String name) {
            return headers.firstValue(name).map(Reply::number).orElse(OptionalDouble.empty());
        }

        private static OptionalDouble number(String text) {
            try {
                return OptionalDouble.of(Double.parseDouble(text.trim()));
            } catch (NumberFormatException malformed) {
                return OptionalDouble.empty();
            }
        }

        private static long millis(OptionalDouble seconds) {
            double value = seconds.orElse(-1D);
            return Double.isFinite(value) && value >= 0D ? (long) Math.ceil(value * 1000D) : -1L;
        }
    }

    private static final class Lane<T> {
        final String name;
        private final Deque<Item<T>> pending = new ArrayDeque<>();
        private int taken;
        volatile Batch<T> inFlight;
        long notBefore = Long.MIN_VALUE;
        long spacedUntil = Long.MIN_VALUE;
        int attempts;
        int limited;

        Lane(String name) {
            this.name = name;
        }

        synchronized void add(Item<T> item) {
            pending.add(item);
        }

        synchronized Item<T> peek() {
            return pending.peek();
        }

        synchronized boolean take(Item<T> item) {
            if (pending.peek() != item) {
                return false;
            }
            pending.poll();
            return true;
        }

        synchronized void reserve() {
            taken++;
        }

        synchronized int size() {
            return pending.size() + taken;
        }

        synchronized boolean idle() {
            return inFlight == null && pending.isEmpty();
        }

        synchronized List<Item<T>> drain() {
            List<Item<T>> left = new ArrayList<>(pending);
            pending.clear();
            if (inFlight != null) {
                left.addAll(inFlight.items());
                inFlight = null;
            }
            taken = 0;
            return left;
        }

        void finish(List<Item<T>> items, long nextAllowed, Throwable error) {
            synchronized (this) {
                inFlight = null;
                taken = 0;
            }
            attempts = 0;
            limited = 0;
            notBefore = nextAllowed;
            for (Item<T> item : items) {
                if (error == null) {
                    item.done().complete(null);
                } else {
                    item.done().completeExceptionally(error);
                }
            }
        }
    }

    public static final class Builder<T> {

        private final String name;
        private final Function<String, Route<T>> routes;
        private String username;
        private String avatarUrl;
        private String userAgent = "nixLib-Webhook";
        private int maxQueued = 256;
        private int maxRetries = 3;
        private int maxLimitRetries = 10;
        private boolean batching = true;
        private Duration minInterval = Duration.ofSeconds(2);
        private Duration firstRetry = Duration.ofSeconds(1);
        private Duration connectTimeout = Duration.ofSeconds(3);
        private Duration readTimeout = Duration.ofSeconds(5);
        private Logger logger;

        private Builder(String name, Function<String, Route<T>> routes) {
            this.name = Objects.requireNonNull(name, "name");
            this.routes = Objects.requireNonNull(routes, "routes");
        }

        public Builder<T> username(String username) {
            this.username = username;
            return this;
        }

        public Builder<T> avatar(String url) {
            this.avatarUrl = url;
            return this;
        }

        public Builder<T> userAgent(String userAgent) {
            this.userAgent = Objects.requireNonNull(userAgent, "userAgent");
            return this;
        }

        public Builder<T> maxQueued(int messagesPerRoute) {
            if (messagesPerRoute < 1) {
                throw new IllegalArgumentException("maxQueued must be at least 1");
            }
            this.maxQueued = messagesPerRoute;
            return this;
        }

        public Builder<T> maxRetries(int retries) {
            this.maxRetries = Math.max(0, retries);
            return this;
        }

        public Builder<T> maxRateLimitRetries(int retries) {
            this.maxLimitRetries = Math.max(0, retries);
            return this;
        }

        public Builder<T> batching(boolean enabled) {
            this.batching = enabled;
            return this;
        }

        public Builder<T> minInterval(Duration interval) {
            this.minInterval = Objects.requireNonNull(interval, "interval");
            return this;
        }

        public Builder<T> firstRetry(Duration delay) {
            this.firstRetry = Objects.requireNonNull(delay, "delay");
            return this;
        }

        public Builder<T> timeouts(Duration connect, Duration read) {
            this.connectTimeout = Objects.requireNonNull(connect, "connect");
            this.readTimeout = Objects.requireNonNull(read, "read");
            return this;
        }

        public Builder<T> logger(Logger logger) {
            this.logger = logger;
            return this;
        }

        public WebhookDispatcher<T> build() {
            return new WebhookDispatcher<>(this);
        }
    }
}
