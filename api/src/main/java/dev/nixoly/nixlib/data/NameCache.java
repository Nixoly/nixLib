package dev.nixoly.nixlib.data;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.collection.ExpiringCache;
import dev.nixoly.nixlib.concurrent.Futures;
import dev.nixoly.nixlib.database.Database;
import dev.nixoly.nixlib.database.RecordTable;
import dev.nixoly.nixlib.events.Events;
import dev.nixoly.nixlib.events.Subscription;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerJoinEvent;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class NameCache implements AutoCloseable {

    record NameRow(UUID id, String name, String nameLower, long seen) {
    }

    private static final Pattern ID = Pattern.compile("\"id\"\\s*:\\s*\"([0-9a-fA-F]{32})\"");
    private static final Pattern NAME = Pattern.compile("\"name\"\\s*:\\s*\"([A-Za-z0-9_]{1,16})\"");
    private static final Pattern MOJANG_NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");
    private static final NameRow UNAVAILABLE = new NameRow(new UUID(0L, 0L), "", "", 0L);
    private static final String MISSING = "";

    private final RecordTable<NameRow> table;
    private final ExpiringCache<String, UUID> byName;
    private final ExpiringCache<UUID, String> byId;
    private final ExpiringCache<String, String> notFound;
    private final boolean mojang;
    private final String profileUrl;
    private final String sessionUrl;
    private final long minGapNanos;
    private final Executor executor;
    private final HttpClient http;
    private final Object rateLock = new Object();
    private CompletableFuture<Void> ready;
    private long nextRequestAt;
    private Subscription joins;

    private NameCache(Builder builder) {
        this.table = builder.db == null ? null : RecordTable.of(builder.db, builder.table, NameRow.class, "id");
        this.ready = table == null ? CompletableFuture.completedFuture(null) : table.createAsync();
        Futures.logFailure(ready, "create name cache table");
        this.byName = ExpiringCache.builder().maxSize(builder.memorySize).expireAfterAccess(Duration.ofHours(1)).build();
        this.byId = ExpiringCache.builder().maxSize(builder.memorySize).expireAfterAccess(Duration.ofHours(1)).build();
        this.notFound = ExpiringCache.builder().maxSize(1024).expireAfterWrite(builder.negativeTtl).build();
        this.mojang = builder.mojang;
        this.profileUrl = builder.profileUrl;
        this.sessionUrl = builder.sessionUrl;
        this.minGapNanos = Duration.ofMinutes(1).toNanos() / builder.requestsPerMinute;
        this.executor = builder.executor;
        this.http = mojang ? HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build() : null;
    }

    public static Builder builder() {
        return new Builder();
    }

    public NameCache listen() {
        joins = Events.listen(PlayerJoinEvent.class).priority(EventPriority.MONITOR).handler(event -> {
            Player player = event.getPlayer();
            remember(player.getUniqueId(), player.getName());
        });
        return this;
    }

    @Override
    public void close() {
        if (joins != null) {
            joins.close();
            joins = null;
        }
    }

    public UUID cachedId(String name) {
        Player online = Bukkit.getServer() == null ? null : Bukkit.getPlayerExact(name);
        return online != null ? online.getUniqueId() : byName.get(name.toLowerCase(Locale.ROOT));
    }

    public String cachedName(UUID id) {
        Player online = Bukkit.getServer() == null ? null : Bukkit.getPlayer(id);
        return online != null ? online.getName() : byId.get(id);
    }

    public CompletableFuture<UUID> id(String name) {
        Objects.requireNonNull(name, "name");
        UUID cached = cachedId(name);
        if (cached != null) {
            return CompletableFuture.completedFuture(cached);
        }
        String lower = name.toLowerCase(Locale.ROOT);
        if (notFound.get("n:" + lower) != null) {
            return CompletableFuture.completedFuture(null);
        }
        return ready().thenApplyAsync(ignored -> {
            if (table != null) {
                List<NameRow> rows = table.where("name_lower = ? ORDER BY seen DESC", lower);
                if (!rows.isEmpty()) {
                    NameRow row = rows.get(0);
                    byName.put(lower, row.id());
                    byId.put(row.id(), row.name());
                    return row.id();
                }
            }
            NameRow fetched = mojang && MOJANG_NAME.matcher(name).matches() ? fetch(profileUrl + name, null) : null;
            if (fetched == UNAVAILABLE) {
                return null;
            }
            if (fetched == null) {
                notFound.put("n:" + lower, MISSING);
                return null;
            }
            store(fetched);
            return fetched.id();
        }, executor());
    }

    public CompletableFuture<String> name(UUID id) {
        Objects.requireNonNull(id, "id");
        String cached = cachedName(id);
        if (cached != null) {
            return CompletableFuture.completedFuture(cached);
        }
        if (notFound.get("u:" + id) != null) {
            return CompletableFuture.completedFuture(null);
        }
        return ready().thenApplyAsync(ignored -> {
            if (table != null) {
                NameRow row = table.find(id).orElse(null);
                if (row != null) {
                    byName.put(row.nameLower(), id);
                    byId.put(id, row.name());
                    return row.name();
                }
            }
            NameRow fetched = mojang ? fetch(sessionUrl + id.toString().replace("-", ""), id) : null;
            if (fetched == UNAVAILABLE) {
                return null;
            }
            if (fetched == null) {
                notFound.put("u:" + id, MISSING);
                return null;
            }
            store(fetched);
            return fetched.name();
        }, executor());
    }

    public void remember(UUID id, String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        String previous = byId.get(id);
        byName.put(lower, id);
        byId.put(id, name);
        notFound.invalidate("n:" + lower);
        notFound.invalidate("u:" + id);
        if (table != null && !name.equals(previous)) {
            NameRow row = new NameRow(id, name, lower, System.currentTimeMillis());
            Futures.logFailure(ready().thenCompose(ignored -> table.saveAsync(row)), "store name " + name);
        }
    }

    private synchronized CompletableFuture<Void> ready() {
        if (ready.isCompletedExceptionally()) {
            ready = table.createAsync();
        }
        return ready;
    }

    private void store(NameRow row) {
        byName.put(row.nameLower(), row.id());
        byId.put(row.id(), row.name());
        if (table != null) {
            table.save(row);
        }
    }

    private NameRow fetch(String url, UUID expected) {
        waitForSlot();
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5)).GET().build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status == 429 || status >= 500) {
                return UNAVAILABLE;
            }
            if (status != 200) {
                return null;
            }
            Matcher id = ID.matcher(response.body());
            Matcher name = NAME.matcher(response.body());
            if (!id.find() || !name.find()) {
                return null;
            }
            UUID uuid = undashed(id.group(1));
            if (expected != null && !expected.equals(uuid)) {
                return null;
            }
            return new NameRow(uuid, name.group(1), name.group(1).toLowerCase(Locale.ROOT), System.currentTimeMillis());
        } catch (IOException e) {
            NixLib.logger().fine("Mojang lookup failed for " + url + ": " + e.getMessage());
            return UNAVAILABLE;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return UNAVAILABLE;
        }
    }

    private void waitForSlot() {
        long wait;
        synchronized (rateLock) {
            long now = System.nanoTime();
            long slot = Math.max(now, nextRequestAt);
            nextRequestAt = slot + minGapNanos;
            wait = slot - now;
        }
        if (wait > 0) {
            try {
                Thread.sleep(wait / 1_000_000L, (int) (wait % 1_000_000L));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private Executor executor() {
        if (executor != null) {
            return executor;
        }
        return NixLib.get().io();
    }

    static UUID undashed(String hex) {
        return new UUID(Long.parseUnsignedLong(hex.substring(0, 16), 16), Long.parseUnsignedLong(hex.substring(16), 16));
    }

    public static final class Builder {

        private Database db;
        private String table = "name_cache";
        private int memorySize = 5_000;
        private Duration negativeTtl = Duration.ofMinutes(10);
        private boolean mojang = Bukkit.getServer() == null || Bukkit.getOnlineMode();
        private String profileUrl = "https://api.mojang.com/users/profiles/minecraft/";
        private String sessionUrl = "https://sessionserver.mojang.com/session/minecraft/profile/";
        private int requestsPerMinute = 300;
        private Executor executor;

        private Builder() {
        }

        public Builder database(Database db, String table) {
            this.db = Objects.requireNonNull(db, "db");
            this.table = Objects.requireNonNull(table, "table");
            return this;
        }

        public Builder memorySize(int entries) {
            if (entries < 1) {
                throw new IllegalArgumentException("memory size must be at least 1");
            }
            this.memorySize = entries;
            return this;
        }

        public Builder rememberMissesFor(Duration ttl) {
            this.negativeTtl = ttl;
            return this;
        }

        public Builder mojang(boolean enabled) {
            this.mojang = enabled;
            return this;
        }

        public Builder mojangRequestsPerMinute(int limit) {
            if (limit < 1) {
                throw new IllegalArgumentException("limit must be at least 1");
            }
            this.requestsPerMinute = limit;
            return this;
        }

        public Builder executor(Executor executor) {
            this.executor = executor;
            return this;
        }

        Builder endpoints(String profile, String session) {
            this.profileUrl = profile;
            this.sessionUrl = session;
            return this;
        }

        public NameCache build() {
            return new NameCache(this);
        }
    }
}
