package dev.nixoly.nixlib.utils;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.concurrent.TaskQueue;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DiscordWebhook implements AutoCloseable {

    private static final Pattern RETRY_AFTER = Pattern.compile("\"retry_after\"\\s*:\\s*([0-9.]+)");

    private final URI url;
    private final String username;
    private final String avatarUrl;
    private final int maxQueued;
    private final int maxRetries;
    private final HttpClient http;
    private final TaskQueue queue;
    private final AtomicInteger queued = new AtomicInteger();

    private DiscordWebhook(Builder builder) {
        this.url = builder.url;
        this.username = builder.username;
        this.avatarUrl = builder.avatarUrl;
        this.maxQueued = builder.maxQueued;
        this.maxRetries = builder.maxRetries;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        this.queue = new TaskQueue("nixlib-webhook", NixLib.isBootstrapped() ? NixLib.logger() : null);
    }

    public static Builder builder(String url) {
        return new Builder(url);
    }

    public static Message message() {
        return new Message();
    }

    public static Embed embed() {
        return new Embed();
    }

    public CompletableFuture<Void> send(String content) {
        return send(message().content(content));
    }

    public CompletableFuture<Void> send(Message message) {
        Objects.requireNonNull(message, "message");
        if (queued.incrementAndGet() > maxQueued) {
            queued.decrementAndGet();
            return CompletableFuture.failedFuture(new IllegalStateException("webhook queue is full (" + maxQueued + ")"));
        }
        String body = message.json(username, avatarUrl);
        return queue.submit(() -> {
            try {
                post(body);
            } finally {
                queued.decrementAndGet();
            }
        });
    }

    public int queued() {
        return queued.get();
    }

    @Override
    public void close() {
        queue.close();
    }

    private void post(String body) {
        HttpRequest request = HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        for (int attempt = 0; ; attempt++) {
            HttpResponse<String> response;
            try {
                response = http.send(request, HttpResponse.BodyHandlers.ofString());
            } catch (IOException e) {
                throw new CompletionException(e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CompletionException(e);
            }
            int status = response.statusCode();
            if (status >= 200 && status < 300) {
                return;
            }
            if (status == 429 && attempt < maxRetries) {
                sleep(retryAfter(response));
                continue;
            }
            if (status >= 500 && attempt < maxRetries) {
                sleep(Duration.ofSeconds(1L << attempt));
                continue;
            }
            throw new CompletionException(new IOException("webhook answered HTTP " + status + ": " + response.body()));
        }
    }

    static Duration retryAfter(HttpResponse<String> response) {
        Matcher matcher = RETRY_AFTER.matcher(response.body());
        if (matcher.find()) {
            double seconds = Double.parseDouble(matcher.group(1));
            return Duration.ofMillis((long) Math.ceil(seconds * 1000D));
        }
        return response.headers().firstValue("Retry-After")
                .map(value -> Duration.ofMillis((long) Math.ceil(Double.parseDouble(value) * 1000D)))
                .orElse(Duration.ofSeconds(1));
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(Math.min(duration.toMillis(), 60_000L));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CompletionException(e);
        }
    }

    static String quote(String text) {
        StringBuilder out = new StringBuilder(text.length() + 2).append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }

    public static final class Message {

        private String content;
        private String username;
        private String avatarUrl;
        private boolean allowMentions;
        private final List<Embed> embeds = new ArrayList<>(1);

        private Message() {
        }

        public Message content(String content) {
            this.content = content;
            return this;
        }

        public Message username(String username) {
            this.username = username;
            return this;
        }

        public Message avatar(String url) {
            this.avatarUrl = url;
            return this;
        }

        public Message allowMentions(boolean allow) {
            this.allowMentions = allow;
            return this;
        }

        public Message embed(Embed embed) {
            if (embeds.size() == 10) {
                throw new IllegalArgumentException("Discord allows at most 10 embeds per message");
            }
            embeds.add(Objects.requireNonNull(embed, "embed"));
            return this;
        }

        String json(String defaultUsername, String defaultAvatar) {
            if ((content == null || content.isEmpty()) && embeds.isEmpty()) {
                throw new IllegalArgumentException("a webhook message needs content or an embed");
            }
            StringBuilder out = new StringBuilder(128).append('{');
            boolean comma = false;
            comma = jsonField(out, comma, "content", content);
            comma = jsonField(out, comma, "username", username != null ? username : defaultUsername);
            comma = jsonField(out, comma, "avatar_url", avatarUrl != null ? avatarUrl : defaultAvatar);
            if (!allowMentions) {
                out.append(comma ? "," : "").append("\"allowed_mentions\":{\"parse\":[]}");
                comma = true;
            }
            if (!embeds.isEmpty()) {
                out.append(comma ? "," : "").append("\"embeds\":[");
                for (int i = 0; i < embeds.size(); i++) {
                    if (i > 0) {
                        out.append(',');
                    }
                    embeds.get(i).json(out);
                }
                out.append(']');
            }
            return out.append('}').toString();
        }
    }

    public static final class Embed {

        private String title;
        private String description;
        private String url;
        private Integer color;
        private String footer;
        private String thumbnail;
        private String image;
        private String author;
        private Instant timestamp;
        private final List<String[]> fields = new ArrayList<>(2);

        private Embed() {
        }

        public Embed title(String title) {
            this.title = title;
            return this;
        }

        public Embed description(String description) {
            this.description = description;
            return this;
        }

        public Embed url(String url) {
            this.url = url;
            return this;
        }

        public Embed color(int rgb) {
            this.color = rgb & 0xFFFFFF;
            return this;
        }

        public Embed footer(String footer) {
            this.footer = footer;
            return this;
        }

        public Embed author(String author) {
            this.author = author;
            return this;
        }

        public Embed thumbnail(String url) {
            this.thumbnail = url;
            return this;
        }

        public Embed image(String url) {
            this.image = url;
            return this;
        }

        public Embed timestamp(Instant timestamp) {
            this.timestamp = timestamp;
            return this;
        }

        public Embed field(String name, String value, boolean inline) {
            if (fields.size() == 25) {
                throw new IllegalArgumentException("Discord allows at most 25 fields per embed");
            }
            fields.add(new String[]{name, value, Boolean.toString(inline)});
            return this;
        }

        void json(StringBuilder out) {
            out.append('{');
            boolean comma = false;
            comma = jsonField(out, comma, "title", title);
            comma = jsonField(out, comma, "description", description);
            comma = jsonField(out, comma, "url", url);
            if (color != null) {
                out.append(comma ? "," : "").append("\"color\":").append(color);
                comma = true;
            }
            if (timestamp != null) {
                comma = jsonField(out, comma, "timestamp", timestamp.toString());
            }
            comma = nested(out, comma, "footer", "text", footer);
            comma = nested(out, comma, "author", "name", author);
            comma = nested(out, comma, "thumbnail", "url", thumbnail);
            comma = nested(out, comma, "image", "url", image);
            if (!fields.isEmpty()) {
                out.append(comma ? "," : "").append("\"fields\":[");
                for (int i = 0; i < fields.size(); i++) {
                    String[] f = fields.get(i);
                    out.append(i > 0 ? "," : "").append("{\"name\":").append(quote(f[0]))
                            .append(",\"value\":").append(quote(f[1])).append(",\"inline\":").append(f[2]).append('}');
                }
                out.append(']');
            }
            out.append('}');
        }
    }

    private static boolean jsonField(StringBuilder out, boolean comma, String key, String value) {
        if (value == null) {
            return comma;
        }
        out.append(comma ? "," : "").append('"').append(key).append("\":").append(quote(value));
        return true;
    }

    private static boolean nested(StringBuilder out, boolean comma, String key, String inner, String value) {
        if (value == null) {
            return comma;
        }
        out.append(comma ? "," : "").append('"').append(key).append("\":{\"").append(inner).append("\":")
                .append(quote(value)).append('}');
        return true;
    }

    public static final class Builder {

        private final URI url;
        private String username;
        private String avatarUrl;
        private int maxQueued = 100;
        private int maxRetries = 3;

        private Builder(String url) {
            if (url == null || !(url.startsWith("https://") || url.startsWith("http://"))) {
                throw new IllegalArgumentException("webhook url must be http(s): " + url);
            }
            this.url = URI.create(url);
        }

        public Builder username(String username) {
            this.username = username;
            return this;
        }

        public Builder avatar(String url) {
            this.avatarUrl = url;
            return this;
        }

        public Builder maxQueued(int messages) {
            if (messages < 1) {
                throw new IllegalArgumentException("maxQueued must be at least 1");
            }
            this.maxQueued = messages;
            return this;
        }

        public Builder maxRetries(int retries) {
            this.maxRetries = Math.max(0, retries);
            return this;
        }

        public DiscordWebhook build() {
            return new DiscordWebhook(this);
        }
    }
}
