package dev.nixoly.nixlib.messages;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.config.ConfigException;
import dev.nixoly.nixlib.config.template.SyncOptions;
import dev.nixoly.nixlib.config.template.SyncResult;
import dev.nixoly.nixlib.config.template.TemplateSync;
import dev.nixoly.nixlib.config.yaml.YamlFiles;
import dev.nixoly.nixlib.config.yaml.YamlReader;
import dev.nixoly.nixlib.utils.ColorUtils;
import dev.nixoly.nixlib.utils.ResourceFiles;
import dev.nixoly.nixlib.utils.SoundUtils;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.title.Title;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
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
import java.util.function.BinaryOperator;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public final class Messages {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z0-9_.-]+)}");
    private static final Pattern PERCENT_PLACEHOLDER = Pattern.compile("\\{([A-Za-z0-9_.-]+)}|(%[A-Za-z0-9_.-]+%)");
    private static final Pattern EVENT_TAG = Pattern.compile("(?i)<(?:click|hover|insert(?:ion)?):");
    private static final Pattern HOOK_TOKEN = Pattern.compile("%[A-Za-z0-9-]+(?:_[^%]*)?%");
    private static final Pattern ACTIVE_TAG = Pattern.compile("(?i)\\\\*<(?=(?:click|hover|insert(?:ion)?|arg)[:>])");
    private static final char OWN_TAG = '\u0001';
    private static final Pattern NAMESPACE = Pattern.compile("(?i)^minecraft:");
    private static final String LOCALE = "{locale}";
    private static final String PREFIX_KEY = "prefix";
    private static final int MAX_CLIENT_LOCALES = 256;

    private final Plugin plugin;
    private final String folder;
    private final String defaultLocale;
    private final Set<String> reportedMissing = ConcurrentHashMap.newKeySet();
    private final BiFunction<CommandSender, String, String> placeholders;
    private final Supplier<String> language;
    private final List<String> bundled;
    private final String filePrefix;
    private final String fileSuffix;
    private final String versionKey;
    private final BinaryOperator<String> migration;
    private final Pattern pattern;
    private volatile Tables tables = new Tables(Map.of(), Map.of());

    private Messages(Builder builder) {
        this.plugin = builder.plugin;
        this.folder = builder.folder;
        this.defaultLocale = builder.defaultLocale;
        this.placeholders = builder.placeholders;
        this.language = builder.language;
        this.bundled = builder.bundled;
        int at = builder.fileName.indexOf(LOCALE);
        this.filePrefix = builder.fileName.substring(0, at);
        this.fileSuffix = builder.fileName.substring(at + LOCALE.length());
        this.versionKey = builder.versionKey;
        this.migration = builder.migration;
        this.pattern = builder.percent ? PERCENT_PLACEHOLDER : PLACEHOLDER;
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

    /** The text as written in the file, with only the prefix filled in. Lists are joined with line breaks. */
    public String raw(CommandSender target, String key) {
        return String.join("\n", rawLines(target, key));
    }

    public List<String> rawLines(CommandSender target, String key) {
        Entry entry = find(target, key);
        if (entry == null) {
            warnMissing(key);
            return List.of(key);
        }
        return entry.lines.stream().map(Line::raw).toList();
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
        Set<String> names = new LinkedHashSet<>(bundled);
        if (names.isEmpty()) {
            names.addAll(locales(ResourceFiles.list(plugin, folder)));
        }
        try (Stream<Path> files = Files.list(dir)) {
            names.addAll(locales(files.filter(Files::isRegularFile).map(file -> file.getFileName().toString()).toList()));
        } catch (IOException e) {
            throw new ConfigException("failed to list " + dir, e);
        }

        Map<String, Map<String, String>> raw = new HashMap<>();
        for (String name : names) {
            Map<String, String> texts = load(dir, name);
            if (texts != null) {
                raw.put(normalize(name), texts);
            }
        }
        Map<String, Map<String, Entry>> loaded = new HashMap<>();
        for (Map.Entry<String, Map<String, String>> locale : raw.entrySet()) {
            loaded.put(locale.getKey(), compile(locale.getValue(), raw.get(defaultLocale)));
        }
        tables = new Tables(Map.copyOf(loaded), Map.copyOf(raw));
        reportedMissing.clear();
    }

    private List<String> locales(List<String> fileNames) {
        return fileNames.stream()
                .filter(name -> name.length() > filePrefix.length() + fileSuffix.length()
                        && name.startsWith(filePrefix) && name.endsWith(fileSuffix))
                .map(name -> name.substring(filePrefix.length(), name.length() - fileSuffix.length()))
                .toList();
    }

    private Map<String, String> load(Path dir, String locale) {
        String name = filePrefix + locale + fileSuffix;
        String template = bundledText(name);
        try {
            return read(dir.resolve(name), template, language == null || normalize(language.get()).equals(normalize(locale)));
        } catch (ConfigException broken) {
            Map<String, String> before = tables.raw.get(normalize(locale));
            plugin.getLogger().warning(broken.getMessage() + ". " + (before != null ? "The previous texts stay in use until it is fixed."
                    : template != null ? "The default texts are used until it is fixed." : "It is skipped until it is fixed."));
            return before != null || template == null ? before : flatten(YamlReader.readAsWritten(template, false));
        }
    }

    private String bundledText(String name) {
        try (InputStream in = plugin.getResource(folder + "/" + name)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new ConfigException("failed to read bundled " + folder + "/" + name, e);
        }
    }

    private Map<String, String> read(Path file, String template, boolean inUse) {
        try {
            String current = Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : null;
            if (template == null) {
                return flatten(YamlReader.readAsWritten(current, false));
            }
            SyncResult result = TemplateSync.synchronize(template, current, SyncOptions.create()
                    .versionKey(versionKey)
                    .migrate(migration)
                    .onWarning(inUse ? warning -> plugin.getLogger().warning(folder + "/" + file.getFileName() + ": " + warning) : null));
            if (result.changed()) {
                write(file, current, result.mergedYaml(), inUse);
            }
            return flatten(YamlReader.readAsWritten(result.mergedYaml(), false));
        } catch (IOException e) {
            throw new ConfigException("could not read " + file, e);
        } catch (ConfigException | YAMLException | IllegalStateException e) {
            throw new ConfigException(file + ": " + e.getMessage(), e);
        }
    }

    private void write(Path file, String current, String merged, boolean inUse) {
        try {
            Path copy = YamlFiles.rewrite(file, current, merged, versionKey);
            if (copy != null && inUse) {
                plugin.getLogger().warning(file + " was rewritten, " + copy.getFileName() + " keeps it as it was.");
            }
        } catch (IOException e) {
            plugin.getLogger().warning("could not write " + file + " (" + e + "). Its texts are used all the same.");
        }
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
        if (resolved != null && countEvents(resolved) > countEvents(line.template)) {
            resolved = withoutAddedEvents(line.template, text -> resolver.apply(target, text));
        }
        return line.parsed != null
                ? ParsedLine.uncached(ColorUtils.convertLegacy(resolved), line.marked).fill(values)
                : ColorUtils.translate(resolved);
    }

    private static long countEvents(String text) {
        return ACTIVE_TAG.matcher(text).results().count();
    }

    private static String withoutAddedEvents(String template, UnaryOperator<String> resolver) {
        StringBuilder asked = new StringBuilder(template.length());
        Matcher token = HOOK_TOKEN.matcher(template);
        int copied = 0;
        while (token.find()) {
            asked.append(template.substring(copied, token.start()).replace('<', OWN_TAG)).append(token.group());
            copied = token.end();
        }
        asked.append(template.substring(copied).replace('<', OWN_TAG));
        String answer = resolver.apply(asked.toString());
        boolean forged = asked.chars().filter(c -> c == OWN_TAG).count() != answer.chars().filter(c -> c == OWN_TAG).count();
        return forged ? template : ACTIVE_TAG.matcher(answer).replaceAll("\\\\<").replace(OWN_TAG, '<');
    }

    private static void playSound(CommandSender target, String spec) {
        if (!(target instanceof Player player) || spec.isBlank()) {
            return;
        }
        String[] parts = NAMESPACE.matcher(spec.trim()).replaceFirst("").split("[\\s:]+");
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
        Object client = language != null ? language.get() : target instanceof Player player ? player.locale() : null;
        if (client == null) {
            client = Locale.ROOT;
        }
        List<Map<String, Entry>> chain = current.byClient.get(client);
        if (chain == null) {
            chain = chain(current.byName, client);
            if (current.byClient.size() < MAX_CLIENT_LOCALES) {
                current.byClient.put(client, chain);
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

    private List<Map<String, Entry>> chain(Map<String, Map<String, Entry>> byName, Object client) {
        List<Map<String, Entry>> chain = new ArrayList<>(3);
        String wanted = normalize(client.toString());
        int region = wanted.indexOf('_');
        for (String name : List.of(wanted, region < 0 ? wanted : wanted.substring(0, region), defaultLocale)) {
            Map<String, Entry> table = byName.get(name);
            if (table != null && !chain.contains(table)) {
                chain.add(table);
            }
        }
        return chain;
    }

    private Component missing(String key) {
        warnMissing(key);
        return Component.text(key);
    }

    private void warnMissing(String key) {
        if (reportedMissing.add(key)) {
            plugin.getLogger().warning("Missing message '" + key + "' in " + folder + "/" + filePrefix + defaultLocale + fileSuffix);
        }
    }

    private Map<String, Entry> compile(Map<String, String> own, Map<String, String> fallback) {
        String prefix = own.get(PREFIX_KEY);
        if (prefix == null && fallback != null) {
            prefix = fallback.get(PREFIX_KEY);
        }
        Map<String, Entry> out = new HashMap<>(own.size() * 2);
        for (Map.Entry<String, String> e : own.entrySet()) {
            out.put(e.getKey(), Entry.of(e.getValue(), prefix == null ? "" : prefix, pattern));
        }
        return out;
    }

    private Map<String, String> flatten(Map<String, Object> data) {
        Map<String, String> flat = new HashMap<>();
        flatten("", data, flat);
        flat.remove(versionKey);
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

    private record Tables(Map<String, Map<String, Entry>> byName, Map<String, Map<String, String>> raw,
                          Map<Object, List<Map<String, Entry>>> byClient) {

        Tables(Map<String, Map<String, Entry>> byName, Map<String, Map<String, String>> raw) {
            this(byName, raw, new ConcurrentHashMap<>());
        }
    }

    private record Entry(List<Line> lines) {

        static Entry of(String text, String prefix, Pattern pattern) {
            if (text.isEmpty()) {
                return new Entry(List.of());
            }
            String[] split = text.split("\n", -1);
            List<Line> lines = new ArrayList<>(split.length);
            for (String part : split) {
                lines.add(Line.of(part, prefix, pattern));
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

    private record Line(Kind kind, String raw, String template, List<String> marked, ParsedLine parsed) {

        static Line of(String written, String prefix, Pattern pattern) {
            String line = ParsedLine.withoutMarks(written);
            Kind kind = Kind.of(line);
            boolean tagged = kind != Kind.CHAT || line.regionMatches(true, 0, Kind.CHAT.tag, 0, Kind.CHAT.tag.length());
            String text = tagged ? line.substring(kind.tag.length()).stripLeading() : line;
            String raw = line.replace("{" + PREFIX_KEY + "}", prefix);
            if (kind == Kind.SOUND) {
                return new Line(kind, raw, text, List.of(), null);
            }
            text = text.replace("{" + PREFIX_KEY + "}", prefix);
            BitSet events = events(text);
            List<String> marked = new ArrayList<>(0);
            Matcher m = pattern.matcher(text);
            StringBuilder out = new StringBuilder(text.length() + 16);
            boolean args = false;
            while (m.find()) {
                String name = m.group(1) != null ? m.group(1) : m.group(2);
                String replacement = events.get(m.start()) ? ParsedLine.mark(name, marked) : "<arg:'" + name + "'>";
                m.appendReplacement(out, Matcher.quoteReplacement(replacement));
                args = true;
            }
            m.appendTail(out);
            String template = out.toString();
            return new Line(kind, raw, template, List.copyOf(marked),
                    args ? ParsedLine.of(ColorUtils.convertLegacy(template), marked) : null);
        }

        Component render(Map<String, Object> values) {
            return parsed == null ? ColorUtils.translate(template) : parsed.fill(values);
        }

        /** The characters inside click, hover and insertion tags, where MiniMessage reads plain text instead of tags. */
        private static BitSet events(String text) {
            BitSet inside = new BitSet();
            Matcher tag = EVENT_TAG.matcher(text);
            int from = 0;
            while (tag.find(from)) {
                int end = tagEnd(text, tag.end());
                inside.set(tag.start(), end);
                from = end;
            }
            return inside;
        }

        private static int tagEnd(String text, int from) {
            for (int i = from; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == '\\') {
                    i++;
                } else if (c == '>') {
                    return i;
                } else if (c == '\'' || c == '"') {
                    int close = i + 1;
                    while (close < text.length() && text.charAt(close) != c) {
                        close += text.charAt(close) == '\\' ? 2 : 1;
                    }
                    if (close < text.length()) {
                        i = close;
                    }
                }
            }
            return text.length();
        }
    }

    public static final class Builder {

        private final Plugin plugin;
        private String folder = "lang";
        private String defaultLocale = "en";
        private BiFunction<CommandSender, String, String> placeholders;
        private Supplier<String> language;
        private List<String> bundled = List.of();
        private String fileName = LOCALE + ".yml";
        private String versionKey = "config-version";
        private BinaryOperator<String> migration;
        private boolean percent;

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

        /** One language for everybody, asked again for every message, instead of each player's client language. The other files only log errors. */
        public Builder language(Supplier<String> language) {
            this.language = language;
            return this;
        }

        /** Names the bundled locales when the plugin jar cannot be listed, for example because the code is loaded from memory. */
        public Builder bundled(String... locales) {
            this.bundled = List.of(locales);
            return this;
        }

        /** Another file name such as {@code "lang_{locale}.yml"}. */
        public Builder fileName(String pattern) {
            if (!pattern.contains(LOCALE)) {
                throw new IllegalArgumentException("the file name needs " + LOCALE + ": " + pattern);
            }
            this.fileName = pattern;
            return this;
        }

        public Builder versionKey(String key) {
            this.versionKey = Objects.requireNonNull(key, "key");
            return this;
        }

        /** See {@link SyncOptions#migrate}. */
        public Builder migrate(BinaryOperator<String> step) {
            this.migration = step;
            return this;
        }

        /** Also fills values written as {@code %name%}. Cannot be combined with {@link #placeholders}, which owns those. */
        public Builder percentPlaceholders() {
            this.percent = true;
            return this;
        }

        public Messages build() {
            if (percent && placeholders != null) {
                throw new IllegalStateException("percentPlaceholders and placeholders both read %name%, pick one");
            }
            Messages messages = new Messages(this);
            messages.reload();
            return messages;
        }
    }
}
