package dev.nixoly.nixlib.utils;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;

import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.logging.Logger;

public final class DebugLog {

    private final Logger logger;
    private final Map<Audience, Set<String>> watchers = new ConcurrentHashMap<>();
    private volatile Set<String> enabled = Set.of();
    private volatile boolean all;
    private volatile FileLog file;
    private volatile String format = "&8[&7debug&8/&e{category}&8] &7{message}";

    private DebugLog(Logger logger) {
        this.logger = logger;
    }

    public static DebugLog create(Logger logger) {
        return new DebugLog(Objects.requireNonNull(logger, "logger"));
    }

    public DebugLog categories(Collection<String> categories) {
        Set<String> next = new HashSet<>();
        boolean wildcard = false;
        for (String category : categories) {
            String key = key(category);
            if (key.equals("*") || key.equals("all")) {
                wildcard = true;
            } else if (!key.isEmpty()) {
                next.add(key);
            }
        }
        this.enabled = Set.copyOf(next);
        this.all = wildcard;
        return this;
    }

    public synchronized void enable(String category) {
        String key = key(category);
        if (key.equals("*") || key.equals("all")) {
            all = true;
            return;
        }
        Set<String> next = new HashSet<>(enabled);
        next.add(key);
        enabled = Set.copyOf(next);
    }

    public synchronized void disable(String category) {
        String key = key(category);
        if (key.equals("*") || key.equals("all")) {
            all = false;
            enabled = Set.of();
            return;
        }
        Set<String> next = new HashSet<>(enabled);
        next.remove(key);
        enabled = Set.copyOf(next);
    }

    public boolean enabled(String category) {
        if (all) return true;
        if (enabled.isEmpty() && watchers.isEmpty()) return false;
        String key = key(category);
        return enabled.contains(key) || watched(key);
    }

    public Set<String> categories() {
        return enabled;
    }

    public DebugLog toFile(FileLog file) {
        this.file = file;
        return this;
    }

    public DebugLog format(String template) {
        this.format = Objects.requireNonNull(template, "template");
        return this;
    }

    public void watch(Audience audience, String category) {
        String key = key(category);
        watchers.computeIfAbsent(audience, a -> ConcurrentHashMap.newKeySet()).add(key.equals("all") ? "*" : key);
    }

    public void unwatch(Audience audience) {
        watchers.remove(audience);
    }

    public void debug(String category, Supplier<String> message) {
        if (enabled(category)) {
            emit(category, message.get());
        }
    }

    public void debug(String category, String message) {
        if (enabled(category)) {
            emit(category, message);
        }
    }

    private void emit(String category, String message) {
        String key = key(category);
        if (all || enabled.contains(key)) {
            logger.info("[debug/" + category + "] " + message);
            FileLog target = file;
            if (target != null) {
                target.log("[" + category + "] " + message);
            }
        }
        if (!watchers.isEmpty()) {
            Component line = null;
            for (Map.Entry<Audience, Set<String>> entry : watchers.entrySet()) {
                Set<String> wanted = entry.getValue();
                if (wanted.contains(key) || wanted.contains("*")) {
                    if (line == null) {
                        line = ColorUtils.translate(format.replace("{category}", category))
                                .replaceText(builder -> builder.matchLiteral("{message}").replacement(message));
                    }
                    entry.getKey().sendMessage(line);
                }
            }
        }
    }

    private boolean watched(String key) {
        for (Set<String> wanted : watchers.values()) {
            if (wanted.contains(key) || wanted.contains("*")) {
                return true;
            }
        }
        return false;
    }

    private static String key(String category) {
        return category == null ? "" : category.trim().toLowerCase(Locale.ROOT);
    }
}
