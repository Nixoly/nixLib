package dev.nixoly.nixlib.utils;

import dev.nixoly.nixlib.NixLib;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

public final class DiscordWebhook implements AutoCloseable {

    private static final String ROUTE = "webhook";
    private static final String BLANK = "\u200b";
    private static final int MAX_EMBEDS = 10;
    private static final int MAX_EMBED_TEXT = 6000;
    private static final int MAX_CONTENT = 2000;
    private static final int MAX_USERNAME = 80;
    private static final int MAX_NAME = 256;
    private static final int MAX_DESCRIPTION = 4096;
    private static final int MAX_FIELD_VALUE = 1024;
    private static final int MAX_FOOTER = 2048;

    private final String username;
    private final String avatarUrl;
    private final boolean batching;
    private final WebhookDispatcher<Message> dispatcher;

    private DiscordWebhook(Builder builder) {
        this.username = builder.username;
        this.avatarUrl = builder.avatarUrl;
        this.batching = builder.batching;
        WebhookDispatcher.Route<Message> route = new WebhookDispatcher.Route<>(builder.url.toString(), message -> message);
        this.dispatcher = WebhookDispatcher.<Message>builder("nixlib-webhook", name -> route)
                .username(username)
                .avatar(avatarUrl)
                .maxQueued(builder.maxQueued)
                .maxRetries(builder.maxRetries)
                .maxRateLimitRetries(builder.maxRetries)
                .batching(batching)
                .minInterval(builder.minInterval)
                .timeouts(Duration.ofSeconds(5), Duration.ofSeconds(10))
                .logger(NixLib.logger())
                .build();
    }

    public static Builder builder(String url) {
        return new Builder(url);
    }

    public static Message message() {
        return new Message();
    }

    public static Message rawMessage(String json) {
        Message message = new Message();
        message.raw = Objects.requireNonNull(json, "json");
        return message;
    }

    public static Embed embed() {
        return new Embed();
    }

    public CompletableFuture<Void> send(String content) {
        return send(message().content(content));
    }

    public CompletableFuture<Void> send(Message message) {
        Objects.requireNonNull(message, "message");
        if (batching && !message.isEmpty()) {
            return dispatcher.send(ROUTE, message);
        }
        return dispatcher.send(ROUTE, rawMessage(message.json(username, avatarUrl)));
    }

    public int queued() {
        return dispatcher.queued();
    }

    public boolean close(Duration timeout) {
        return dispatcher.close(timeout);
    }

    @Override
    public void close() {
        dispatcher.close();
    }

    private static void quote(StringBuilder out, String text) {
        out.append('"');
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
                        out.append(c < 0x10 ? "\\u000" : "\\u001").append(Character.forDigit(c & 0xF, 16));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }

    public static final class Message {

        private String content;
        private String username;
        private String avatarUrl;
        private boolean allowMentions;
        private String raw;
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
            if (embeds.size() == MAX_EMBEDS) {
                throw new IllegalArgumentException("Discord allows at most 10 embeds per message");
            }
            embeds.add(Objects.requireNonNull(embed, "embed"));
            return this;
        }

        boolean isEmpty() {
            return raw == null && (content == null || content.isEmpty()) && embeds.isEmpty();
        }

        boolean accepts(Message next) {
            if (raw != null || next.raw != null || allowMentions != next.allowMentions
                    || !Objects.equals(username, next.username) || !Objects.equals(avatarUrl, next.avatarUrl)
                    || embeds.size() + next.embeds.size() > MAX_EMBEDS) {
                return false;
            }
            int text = contentLength() + next.contentLength() + (contentLength() > 0 && next.contentLength() > 0 ? 1 : 0);
            return text <= MAX_CONTENT && embedLength() + next.embedLength() <= MAX_EMBED_TEXT;
        }

        Message merge(Message next) {
            Message out = new Message();
            out.username = username;
            out.avatarUrl = avatarUrl;
            out.allowMentions = allowMentions;
            boolean both = contentLength() > 0 && next.contentLength() > 0;
            out.content = both ? content + "\n" + next.content : contentLength() > 0 ? content : next.content;
            out.embeds.addAll(embeds);
            out.embeds.addAll(next.embeds);
            return out;
        }

        private int contentLength() {
            return content == null ? 0 : content.length();
        }

        private int embedLength() {
            int total = 0;
            for (Embed embed : embeds) {
                total += embed.length();
            }
            return total;
        }

        String json(String defaultUsername, String defaultAvatar) {
            if (raw != null) {
                return raw;
            }
            if (isEmpty()) {
                throw new IllegalArgumentException("a webhook message needs content or an embed");
            }
            StringBuilder out = new StringBuilder(128).append('{');
            boolean comma = false;
            comma = jsonField(out, comma, "content", clip(content, MAX_CONTENT));
            comma = jsonField(out, comma, "username", clip(firstFilled(username, defaultUsername), MAX_USERNAME));
            comma = jsonField(out, comma, "avatar_url", firstFilled(avatarUrl, defaultAvatar));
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
        private String footerIcon;
        private String author;
        private String authorUrl;
        private String authorIcon;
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
            return footer(footer, null);
        }

        public Embed footer(String footer, String iconUrl) {
            this.footer = footer;
            this.footerIcon = iconUrl;
            return this;
        }

        public Embed author(String author) {
            return author(author, null, null);
        }

        public Embed author(String author, String url, String iconUrl) {
            this.author = author;
            this.authorUrl = url;
            this.authorIcon = iconUrl;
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
            fields.add(new String[]{filled(name, MAX_NAME), filled(value, MAX_FIELD_VALUE), Boolean.toString(inline)});
            return this;
        }

        int length() {
            int total = textLength(title, MAX_NAME) + textLength(description, MAX_DESCRIPTION)
                    + textLength(footer, MAX_FOOTER) + textLength(author, MAX_NAME);
            for (String[] field : fields) {
                total += field[0].length() + field[1].length();
            }
            return total;
        }

        void json(StringBuilder out) {
            out.append('{');
            boolean comma = false;
            comma = jsonField(out, comma, "title", clip(title, MAX_NAME));
            comma = jsonField(out, comma, "description", clip(description, MAX_DESCRIPTION));
            comma = jsonField(out, comma, "url", url);
            if (color != null) {
                out.append(comma ? "," : "").append("\"color\":").append(color);
                comma = true;
            }
            if (timestamp != null) {
                comma = jsonField(out, comma, "timestamp", timestamp.toString());
            }
            comma = nested(out, comma, "footer", "text", clip(footer, MAX_FOOTER), null, footerIcon);
            comma = nested(out, comma, "author", "name", clip(author, MAX_NAME), authorUrl, authorIcon);
            comma = nested(out, comma, "thumbnail", "url", thumbnail, null, null);
            comma = nested(out, comma, "image", "url", image, null, null);
            if (!fields.isEmpty()) {
                out.append(comma ? "," : "").append("\"fields\":[");
                for (int i = 0; i < fields.size(); i++) {
                    String[] f = fields.get(i);
                    out.append(i > 0 ? "," : "").append("{\"name\":");
                    quote(out, f[0]);
                    out.append(",\"value\":");
                    quote(out, f[1]);
                    out.append(",\"inline\":").append(f[2]).append('}');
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
        out.append(comma ? "," : "").append('"').append(key).append("\":");
        quote(out, value);
        return true;
    }

    private static boolean nested(StringBuilder out, boolean comma, String key, String inner, String value, String url, String iconUrl) {
        if (value == null && url == null && iconUrl == null) {
            return comma;
        }
        out.append(comma ? "," : "").append('"').append(key).append("\":{");
        boolean more = jsonField(out, false, inner, value);
        more = jsonField(out, more, "url", url);
        jsonField(out, more, "icon_url", iconUrl);
        out.append('}');
        return true;
    }

    private static String clip(String text, int max) {
        return StringUtils.truncate(text, max, "...");
    }

    private static String firstFilled(String own, String fallback) {
        return !StringUtils.isBlank(own) ? own : !StringUtils.isBlank(fallback) ? fallback : null;
    }

    private static String filled(String text, int max) {
        return text == null || text.isEmpty() ? BLANK : clip(text, max);
    }

    private static int textLength(String text, int max) {
        return text == null ? 0 : Math.min(max, text.length());
    }

    public static final class Builder {

        private final URI url;
        private String username;
        private String avatarUrl;
        private int maxQueued = 100;
        private int maxRetries = 3;
        private boolean batching;
        private Duration minInterval = Duration.ZERO;

        private Builder(String url) {
            if (url == null || !(url.startsWith("https://") || url.startsWith("http://"))) {
                throw new IllegalArgumentException("webhook url must be http(s)");
            }
            try {
                this.url = new URI(url);
            } catch (URISyntaxException e) {
                throw new IllegalArgumentException("webhook url is not valid: " + e.getReason() + " at index " + e.getIndex());
            }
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

        public Builder batching(boolean enabled) {
            this.batching = enabled;
            return this;
        }

        public Builder minInterval(Duration interval) {
            this.minInterval = Objects.requireNonNull(interval, "interval");
            return this;
        }

        public DiscordWebhook build() {
            return new DiscordWebhook(this);
        }
    }
}
