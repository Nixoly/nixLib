package dev.nixoly.nixlib.messages;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.config.ConfigException;
import dev.nixoly.nixlib.config.template.SyncOptions;
import dev.nixoly.nixlib.config.template.TemplateSync;
import dev.nixoly.nixlib.config.yaml.YamlReader;
import dev.nixoly.nixlib.utils.ColorUtils;
import dev.nixoly.nixlib.utils.ResourceFiles;
import dev.nixoly.nixlib.utils.SoundUtils;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ComponentLike;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.title.Title;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public final class Messages {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z0-9_.-]+)}");
    private static final String VERSION_KEY = "config-version";
    private static final String PREFIX_KEY = "prefix";
    private static final int MAX_CLIENT_LOCALES = 256;

    private final Plugin plugin;
    private final String folder;
    private final String defaultLocale;
    private final Set<String> reportedMissing = ConcurrentHashMap.newKeySet();
    private final BiFunction<CommandSender, String, String> placeholders;
    private volatile Tables tables = new Tables(Map.of());

    private Messages(Builder builder) {
        this.plugin = builder.plugin;
        this.folder = builder.folder;
        this.defaultLocale = builder.defaultLocale;
        this.placeholders = builder.placeholders;
    }

    public static Builder builder(Plugin plugin) {
        return new Builder(Objects.requireNonNull(plugin, "plugin"));
    }

    public void send(CommandSender target, String key, Object... pairs) {
        Entry entry = find(target, key);
        if (entry == null) {
            target.sendMessage(missing(key));
            return;
        }
        if (entry.lines.isEmpty()) {
            return;
        }
        Map<String, Object> values = values(pairs);
        Component title = null;
        Component subtitle = null;
        for (Line line : entry.lines) {
            switch (line.kind) {
                case CHAT -> target.sendMessage(render(target, line, values));
                case ACTION_BAR -> target.sendActionBar(render(target, line, values));
                case TITLE -> title = render(target, line, values);
                case SUBTITLE -> subtitle = render(target, line, values);
                case SOUND -> playSound(target, line.template);
            }
        }
        if (title != null || subtitle != null) {
            target.showTitle(Title.title(title == null ? Component.empty() : title,
                    subtitle == null ? Component.empty() : subtitle));
        }
    }

    public Component get(CommandSender target, String key, Object... pairs) {
        List<Component> lines = lines(target, key, pairs);
        if (lines.size() == 1) {
            return lines.get(0);
        }
        TextComponent.Builder joined = Component.text();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                joined.append(Component.newline());
            }
            joined.append(lines.get(i));
        }
        return joined.build();
    }

    public List<Component> lines(CommandSender target, String key, Object... pairs) {
        Entry entry = find(target, key);
        if (entry == null) {
            return List.of(missing(key));
        }
        Map<String, Object> values = values(pairs);
        List<Component> out = new ArrayList<>(entry.lines.size());
        for (Line line : entry.lines) {
            if (line.kind != Kind.SOUND) {
                out.add(render(target, line, values));
            }
        }
        return out;
    }

    public boolean has(String key) {
        Map<String, Entry> table = tables.byName.get(defaultLocale);
        return table != null && table.containsKey(key);
    }

    public Set<String> locales() {
        return tables.byName.keySet();
    }

    public CompletableFuture<Void> reloadAsync() {
        Executor io = NixLib.isBootstrapped() ? NixLib.get().io() : ForkJoinPool.commonPool();
        return CompletableFuture.runAsync(this::reload, io);
    }

    public void reload() {
        Path dir = plugin.getDataFolder().toPath().resolve(folder);
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new ConfigException("failed to create " + dir, e);
        }
        for (String name : ResourceFiles.list(plugin, folder)) {
            if (!name.endsWith(".yml")) {
                continue;
            }
            try (InputStream bundled = plugin.getResource(folder + "/" + name)) {
                if (bundled != null) {
                    TemplateSync.synchronizeFile(bundled, dir.resolve(name),
                            SyncOptions.create().onWarning(w -> plugin.getLogger().warning(folder + "/" + name + ": " + w)));
                }
            } catch (IOException e) {
                throw new ConfigException("failed to read bundled " + folder + "/" + name, e);
            }
        }

        Map<String, Map<String, String>> raw = new HashMap<>();
        try (Stream<Path> files = Files.list(dir)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                String name = file.getFileName().toString();
                if (!name.endsWith(".yml") || !Files.isRegularFile(file)) {
                    continue;
                }
                raw.put(normalize(name.substring(0, name.length() - 4)), read(file));
            }
        } catch (IOException e) {
            throw new ConfigException("failed to list " + dir, e);
        }

        Map<String, Map<String, Entry>> loaded = new HashMap<>();
        for (Map.Entry<String, Map<String, String>> locale : raw.entrySet()) {
            loaded.put(locale.getKey(), compile(locale.getValue(), raw.get(defaultLocale)));
        }
        tables = new Tables(Map.copyOf(loaded));
        reportedMissing.clear();
    }

    private Component render(CommandSender target, Line line, Map<String, Object> values) {
        BiFunction<CommandSender, String, String> resolver = placeholders;
        if (resolver == null || line.template.indexOf('%') < 0) {
            return line.render(values);
        }
        String resolved = resolver.apply(target, line.template);
        if (line.template.equals(resolved)) {
            return line.render(values);
        }
        return line.hasArgs
                ? ColorUtils.miniMessage(ColorUtils.convertLegacy(resolved), Line.arguments(values))
                : ColorUtils.translate(resolved);
    }

    private static void playSound(CommandSender target, String spec) {
        if (!(target instanceof Player player) || spec.isBlank()) {
            return;
        }
        String[] parts = spec.trim().split("[\\s:]+");
        float volume = parts.length > 1 ? parseFloat(parts[1], 1F) : 1F;
        float pitch = parts.length > 2 ? parseFloat(parts[2], 1F) : 1F;
        SoundUtils.playSound(player, parts[0], volume, pitch);
    }

    private static float parseFloat(String raw, float fallback) {
        try {
            return Float.parseFloat(raw);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private Entry find(CommandSender target, String key) {
        Tables current = tables;
        Locale locale = target instanceof Player player ? player.locale() : Locale.ROOT;
        List<Map<String, Entry>> chain = current.byClient.get(locale);
        if (chain == null) {
            chain = chain(current.byName, locale);
            if (current.byClient.size() < MAX_CLIENT_LOCALES) {
                current.byClient.put(locale, chain);
            }
        }
        for (int i = 0; i < chain.size(); i++) {
            Entry entry = chain.get(i).get(key);
            if (entry != null) {
                return entry;
            }
        }
        return null;
    }

    private List<Map<String, Entry>> chain(Map<String, Map<String, Entry>> byName, Locale locale) {
        List<Map<String, Entry>> chain = new ArrayList<>(3);
        for (String name : List.of(normalize(locale.toString()), normalize(locale.getLanguage()), defaultLocale)) {
            Map<String, Entry> table = byName.get(name);
            if (table != null && !chain.contains(table)) {
                chain.add(table);
            }
        }
        return chain;
    }

    private Component missing(String key) {
        if (reportedMissing.add(key)) {
            plugin.getLogger().warning("Missing message '" + key + "' in " + folder + "/" + defaultLocale + ".yml");
        }
        return Component.text(key);
    }

    private static Map<String, Entry> compile(Map<String, String> own, Map<String, String> fallback) {
        String prefix = own.get(PREFIX_KEY);
        if (prefix == null && fallback != null) {
            prefix = fallback.get(PREFIX_KEY);
        }
        Map<String, Entry> out = new HashMap<>(own.size() * 2);
        for (Map.Entry<String, String> e : own.entrySet()) {
            out.put(e.getKey(), Entry.of(e.getValue(), prefix == null ? "" : prefix));
        }
        return out;
    }

    private static Map<String, String> read(Path file) {
        Map<String, Object> data;
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            data = YamlReader.read(reader);
        } catch (IOException e) {
            throw new ConfigException("failed to read " + file, e);
        } catch (YAMLException | IllegalStateException e) {
            throw new ConfigException("invalid yaml in " + file + ": " + e.getMessage(), e);
        }
        Map<String, String> flat = new HashMap<>();
        flatten("", data, flat);
        flat.remove(VERSION_KEY);
        return flat;
    }

    private static void flatten(String path, Map<?, ?> node, Map<String, String> out) {
        for (Map.Entry<?, ?> e : node.entrySet()) {
            String key = path.isEmpty() ? String.valueOf(e.getKey()) : path + "." + e.getKey();
            Object value = e.getValue();
            if (value instanceof Map<?, ?> child) {
                flatten(key, child, out);
            } else if (value instanceof List<?> list) {
                StringBuilder joined = new StringBuilder();
                for (int i = 0; i < list.size(); i++) {
                    if (i > 0) {
                        joined.append('\n');
                    }
                    joined.append(list.get(i) == null ? "" : list.get(i));
                }
                out.put(key, list.isEmpty() ? "" : joined.toString());
            } else if (value != null) {
                out.put(key, String.valueOf(value));
            }
        }
    }

    private static Map<String, Object> values(Object[] pairs) {
        if (pairs.length == 0) {
            return Map.of();
        }
        if (pairs.length % 2 != 0) {
            throw new IllegalArgumentException("placeholders come in name/value pairs");
        }
        Map<String, Object> out = new HashMap<>(pairs.length);
        for (int i = 0; i < pairs.length; i += 2) {
            if (!(pairs[i] instanceof String name)) {
                throw new IllegalArgumentException("placeholder name at index " + i + " is not a string");
            }
            out.put(name, pairs[i + 1]);
        }
        return out;
    }

    private static String normalize(String locale) {
        return locale.toLowerCase(Locale.ROOT).replace('-', '_');
    }

    private record Tables(Map<String, Map<String, Entry>> byName, Map<Locale, List<Map<String, Entry>>> byClient) {

        Tables(Map<String, Map<String, Entry>> byName) {
            this(byName, new ConcurrentHashMap<>());
        }
    }

    private record Entry(List<Line> lines) {

        static Entry of(String text, String prefix) {
            if (text.isEmpty()) {
                return new Entry(List.of());
            }
            String[] split = text.split("\n", -1);
            List<Line> lines = new ArrayList<>(split.length);
            for (String part : split) {
                lines.add(Line.of(part, prefix));
            }
            return new Entry(List.copyOf(lines));
        }
    }

    private enum Kind {
        CHAT("[chat]"),
        ACTION_BAR("[actionbar]"),
        TITLE("[title]"),
        SUBTITLE("[subtitle]"),
        SOUND("[sound]");

        private final String tag;

        Kind(String tag) {
            this.tag = tag;
        }

        static Kind of(String text) {
            if (text.isEmpty() || text.charAt(0) != '[') {
                return CHAT;
            }
            for (Kind kind : values()) {
                if (text.regionMatches(true, 0, kind.tag, 0, kind.tag.length())) {
                    return kind;
                }
            }
            return CHAT;
        }
    }

    private record Line(Kind kind, String template, String miniTemplate, boolean hasArgs, ParsedLine parsed) {

        static Line of(String raw, String prefix) {
            Kind kind = Kind.of(raw);
            boolean tagged = kind != Kind.CHAT || raw.regionMatches(true, 0, Kind.CHAT.tag, 0, Kind.CHAT.tag.length());
            String text = tagged ? raw.substring(kind.tag.length()).stripLeading() : raw;
            if (kind == Kind.SOUND) {
                return new Line(kind, text, null, false, null);
            }
            Matcher m = PLACEHOLDER.matcher(text);
            StringBuilder out = new StringBuilder(text.length() + 16);
            boolean args = false;
            while (m.find()) {
                String name = m.group(1);
                String replacement;
                if (PREFIX_KEY.equals(name)) {
                    replacement = prefix;
                } else {
                    replacement = "<arg:'" + name + "'>";
                    args = true;
                }
                m.appendReplacement(out, Matcher.quoteReplacement(replacement));
            }
            m.appendTail(out);
            String template = out.toString();
            if (!args) {
                return new Line(kind, template, null, false, null);
            }
            String miniTemplate = ColorUtils.convertLegacy(template);
            return new Line(kind, template, miniTemplate, true, ParsedLine.of(miniTemplate));
        }

        Component render(Map<String, Object> values) {
            if (!hasArgs) {
                return ColorUtils.translate(template);
            }
            return parsed != null ? parsed.fill(values) : ColorUtils.miniMessage(miniTemplate, arguments(values));
        }

        static TagResolver arguments(Map<String, Object> values) {
            return TagResolver.resolver("arg", (queue, context) -> {
                String name = queue.popOr("arg needs a name").value();
                Object value = values.get(name);
                if (value == null) {
                    return Tag.selfClosingInserting(Component.text("{" + name + "}"));
                }
                if (value instanceof ComponentLike component) {
                    return Tag.selfClosingInserting(component);
                }
                return Tag.selfClosingInserting(Component.text(String.valueOf(value)));
            });
        }
    }

    public static final class Builder {

        private final Plugin plugin;
        private String folder = "lang";
        private String defaultLocale = "en";
        private BiFunction<CommandSender, String, String> placeholders;

        private Builder(Plugin plugin) {
            this.plugin = plugin;
        }

        public Builder folder(String folder) {
            if (folder == null || folder.isBlank()) {
                throw new IllegalArgumentException("folder must not be blank");
            }
            this.folder = folder;
            return this;
        }

        public Builder defaultLocale(String locale) {
            if (locale == null || locale.isBlank()) {
                throw new IllegalArgumentException("locale must not be blank");
            }
            this.defaultLocale = normalize(locale);
            return this;
        }

        public Builder placeholders(BiFunction<CommandSender, String, String> placeholders) {
            this.placeholders = placeholders;
            return this;
        }

        public Messages build() {
            Messages messages = new Messages(this);
            messages.reload();
            return messages;
        }
    }
}
