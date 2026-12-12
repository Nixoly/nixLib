package dev.nixoly.nixlib.version;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.events.Events;
import dev.nixoly.nixlib.events.Subscription;
import dev.nixoly.nixlib.scheduler.ScheduledTask;
import dev.nixoly.nixlib.utils.ColorUtils;
import dev.nixoly.nixlib.utils.TimeUtils;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerJoinEvent;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class UpdateChecker {

    public enum Source {
        GITHUB,
        MODRINTH,
        SPIGOT
    }

    public record Result(String current, String latest, String url, boolean newer) {
    }

    private static final Pattern GITHUB_TAG = Pattern.compile("\"tag_name\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern GITHUB_URL = Pattern.compile("\"html_url\"\\s*:\\s*\"([^\"]+/releases/tag/[^\"]+)\"");
    private static final Pattern MODRINTH_VERSION = Pattern.compile("\"version_number\"\\s*:\\s*\"([^\"]+)\"");

    private final String pluginName;
    private final SemanticVersion currentVersion;
    private final String current;
    private final Source source;
    private final String project;
    private final String apiBase;
    private final Duration checkEvery;
    private final String permission;
    private final String message;
    private final boolean notifyOnJoin;
    private final boolean logToConsole;
    private final Executor executor;
    private final HttpClient http;
    private volatile Result last;
    private ScheduledTask timer;
    private Subscription joins;

    private UpdateChecker(Builder builder) {
        this.pluginName = builder.pluginName;
        this.current = builder.current;
        this.currentVersion = SemanticVersion.parseOr(builder.current, SemanticVersion.ZERO);
        this.source = builder.source;
        this.project = builder.project;
        this.apiBase = builder.apiBase;
        this.checkEvery = builder.checkEvery;
        this.permission = builder.permission;
        this.message = builder.message;
        this.notifyOnJoin = builder.notifyOnJoin;
        this.logToConsole = builder.logToConsole;
        this.executor = builder.executor;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NORMAL).build();
    }

    public static Builder github(String pluginName, String currentVersion, String ownerAndRepo) {
        return new Builder(pluginName, currentVersion, Source.GITHUB, ownerAndRepo, "https://api.github.com");
    }

    public static Builder modrinth(String pluginName, String currentVersion, String projectIdOrSlug) {
        return new Builder(pluginName, currentVersion, Source.MODRINTH, projectIdOrSlug, "https://api.modrinth.com");
    }

    public static Builder spigot(String pluginName, String currentVersion, int resourceId) {
        return new Builder(pluginName, currentVersion, Source.SPIGOT, String.valueOf(resourceId), "https://api.spigotmc.org");
    }

    public Result last() {
        return last;
    }

    public CompletableFuture<Result> check() {
        return CompletableFuture.supplyAsync(this::fetch, executor()).thenApply(result -> {
            Result previous = last;
            last = result;
            if (result.newer() && logToConsole && (previous == null || !previous.latest().equals(result.latest()))) {
                NixLib.logger().info(ColorUtils.stripColor(ColorUtils.translate(fill(message, result))));
            }
            return result;
        });
    }

    public synchronized UpdateChecker start() {
        if (timer != null) {
            return this;
        }
        long period = Math.max(20L, TimeUtils.toTicks(checkEvery));
        timer = NixLib.get().scheduler().runAsyncTimer(
                () -> check().exceptionally(error -> {
                    NixLib.logger().fine("Update check for " + pluginName + " failed: " + error.getMessage());
                    return null;
                }), 1L, period);
        if (notifyOnJoin) {
            joins = Events.listen(PlayerJoinEvent.class).priority(EventPriority.MONITOR)
                    .handler(event -> notify(event.getPlayer()));
        }
        return this;
    }

    public synchronized void stop() {
        if (timer != null) {
            timer.cancel();
            timer = null;
        }
        if (joins != null) {
            joins.close();
            joins = null;
        }
    }

    public void notify(Player player) {
        Result result = last;
        if (result != null && result.newer() && (permission.isEmpty() || player.hasPermission(permission))) {
            player.sendMessage(ColorUtils.translate(fill(message, result)));
        }
    }

    Result fetch() {
        String url = switch (source) {
            case GITHUB -> apiBase + "/repos/" + project + "/releases/latest";
            case MODRINTH -> apiBase + "/v2/project/" + project + "/version";
            case SPIGOT -> apiBase + "/legacy/update.php?resource=" + project;
        };
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
                .header("User-Agent", pluginName + "/" + current).GET().build();
        String body;
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new CompletionException(new IOException("HTTP " + response.statusCode() + " from " + url));
            }
            body = response.body();
        } catch (IOException e) {
            throw new CompletionException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CompletionException(e);
        }
        String latest;
        String page;
        if (source == Source.GITHUB) {
            latest = first(GITHUB_TAG, body);
            String html = find(GITHUB_URL, body);
            page = html != null ? html : "https://github.com/" + project + "/releases/latest";
        } else if (source == Source.MODRINTH) {
            latest = first(MODRINTH_VERSION, body);
            page = "https://modrinth.com/project/" + project;
        } else {
            latest = body.trim();
            page = "https://www.spigotmc.org/resources/" + project;
        }
        if (latest.isEmpty()) {
            throw new CompletionException(new IOException("no version in response from " + url));
        }
        SemanticVersion remote = SemanticVersion.parseOr(latest, SemanticVersion.ZERO);
        return new Result(current, latest, page, remote.compareTo(currentVersion) > 0);
    }

    private String fill(String template, Result result) {
        return template.replace("{plugin}", pluginName).replace("{current}", result.current())
                .replace("{latest}", result.latest()).replace("{url}", result.url());
    }

    private static String first(Pattern pattern, String body) {
        String value = find(pattern, body);
        return value == null ? "" : value;
    }

    private static String find(Pattern pattern, String body) {
        Matcher matcher = pattern.matcher(body);
        return matcher.find() ? matcher.group(1) : null;
    }

    private Executor executor() {
        return executor != null ? executor : NixLib.get().io();
    }

    public static final class Builder {

        private final String pluginName;
        private final String current;
        private final Source source;
        private final String project;
        private String apiBase;
        private Duration checkEvery = Duration.ofHours(6);
        private String permission;
        private String message = "&e{plugin} &7has an update: &c{current} &7-> &a{latest} &8({url})";
        private boolean notifyOnJoin = true;
        private boolean logToConsole = true;
        private Executor executor;

        private Builder(String pluginName, String current, Source source, String project, String apiBase) {
            this.pluginName = Objects.requireNonNull(pluginName, "pluginName");
            this.current = Objects.requireNonNull(current, "currentVersion");
            this.source = source;
            if (project == null || project.isBlank()) {
                throw new IllegalArgumentException("project id is empty");
            }
            this.project = project.trim();
            this.apiBase = apiBase;
            this.permission = pluginName.toLowerCase(Locale.ROOT) + ".update";
        }

        public Builder checkEvery(Duration interval) {
            if (interval.compareTo(Duration.ofMinutes(10)) < 0) {
                throw new IllegalArgumentException("check at most every 10 minutes");
            }
            this.checkEvery = interval;
            return this;
        }

        public Builder permission(String permission) {
            this.permission = permission == null ? "" : permission;
            return this;
        }

        public Builder message(String template) {
            this.message = Objects.requireNonNull(template, "template");
            return this;
        }

        public Builder notifyOnJoin(boolean enabled) {
            this.notifyOnJoin = enabled;
            return this;
        }

        public Builder logToConsole(boolean enabled) {
            this.logToConsole = enabled;
            return this;
        }

        public Builder executor(Executor executor) {
            this.executor = executor;
            return this;
        }

        Builder apiBase(String base) {
            this.apiBase = base;
            return this;
        }

        public UpdateChecker build() {
            return new UpdateChecker(this);
        }
    }
}
