package dev.nixoly.nixlib.config;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.concurrent.Futures;
import dev.nixoly.nixlib.config.template.SyncOptions;
import dev.nixoly.nixlib.config.template.SyncResult;
import dev.nixoly.nixlib.config.template.TemplateSync;
import dev.nixoly.nixlib.config.yaml.Nodes;
import dev.nixoly.nixlib.config.yaml.YamlFiles;
import dev.nixoly.nixlib.config.yaml.YamlWriter;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

public final class ConfigFile {

    private final Path file;
    private final String template;
    private final SyncOptions options;
    private final List<Consumer<ConfigView>> listeners = new CopyOnWriteArrayList<>();
    private volatile ConfigView view = ConfigView.empty();
    private volatile long settled;

    private ConfigFile(Path file, String template, SyncOptions options) {
        this.file = file;
        this.template = template;
        this.options = options;
    }

    public static ConfigFile load(Plugin plugin, String resource) {
        return load(plugin, resource, SyncOptions.create()
                .onWarning(message -> plugin.getLogger().warning(resource + ": " + message)));
    }

    public static ConfigFile load(Plugin plugin, String resource, SyncOptions options) {
        InputStream bundled = plugin.getResource(resource);
        if (bundled == null) {
            throw new ConfigException("the plugin jar has no " + resource);
        }
        try (bundled) {
            String template = new String(bundled.readAllBytes(), StandardCharsets.UTF_8);
            return load(plugin.getDataFolder().toPath().resolve(resource), template, options);
        } catch (IOException e) {
            throw new ConfigException("could not read " + resource + " from the plugin jar", e);
        }
    }

    public static ConfigFile load(Path file, String template, SyncOptions options) {
        ConfigFile config = new ConfigFile(Objects.requireNonNull(file, "file"), Objects.requireNonNull(template, "template"),
                Objects.requireNonNull(options, "options"));
        try {
            config.view = config.read();
        } catch (ConfigException broken) {
            NixLib.logger().warning(broken.getMessage() + ". The defaults are used until it is fixed" + config.copyBroken() + ".");
            config.view = new ConfigView(TemplateSync.synchronize(template, null, options).mergedData());
        }
        return config;
    }

    public Path file() {
        return file;
    }

    long settledChecksum() {
        return settled;
    }

    public ConfigView view() {
        return view;
    }

    public ConfigFile onReload(Consumer<ConfigView> listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
        return this;
    }

    public ConfigView reload() {
        return publish(read());
    }

    public CompletableFuture<ConfigView> reloadAsync() {
        return Futures.onGlobal(Futures.io(this::read)).thenApply(this::publish);
    }

    public synchronized void set(String path, Object value) {
        Map<String, Object> changed = copy(view.data());
        if (value == null) {
            Nodes.remove(changed, path);
        } else {
            Nodes.set(changed, path, value);
        }
        view = new ConfigView(changed);
    }

    public synchronized void save() {
        SyncResult result = TemplateSync.synchronize(template, YamlWriter.write(copy(view.data()), Map.of()), options);
        String edited;
        try {
            edited = YamlFiles.changedSince(file, settled);
        } catch (IOException e) {
            throw new ConfigException("could not read " + file, e);
        }
        if (edited != null && options.hasSecrets() && !YamlFiles.keepsValues(edited, result.mergedYaml())) {
            throw new ConfigException(file + " was edited since it was loaded, reload it before saving");
        }
        write(edited, result.mergedYaml());
        view = new ConfigView(result.mergedData());
    }

    private ConfigView publish(ConfigView next) {
        view = next;
        for (Consumer<ConfigView> listener : listeners) {
            listener.accept(next);
        }
        return next;
    }

    private synchronized ConfigView read() {
        String current;
        try {
            current = Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : null;
        } catch (IOException e) {
            throw new ConfigException("could not read " + file, e);
        }
        SyncResult result;
        try {
            result = TemplateSync.synchronize(template, current, options);
        } catch (ConfigException e) {
            throw new ConfigException(file + ": " + e.getMessage(), e);
        }
        if (result.changed()) {
            try {
                if (current != null && result.isUserBehind()) {
                    backUp(current, result.userVersion().toString());
                    current = null;
                }
                write(current, result.mergedYaml());
            } catch (ConfigException e) {
                NixLib.logger().warning(e.getMessage() + ". Its values are used all the same.");
            }
        } else if (current != null && (!options.hasSecrets() || YamlFiles.keepsValues(current, result.mergedYaml()))) {
            settled = YamlFiles.checksum(current);
        }
        return new ConfigView(result.mergedData());
    }

    private void write(String replaced, String yaml) {
        long before = settled;
        settled = YamlFiles.checksum(yaml);
        try {
            Path copy = YamlFiles.rewrite(file, options.hasSecrets() ? null : replaced, yaml, options.versionKey());
            if (copy != null) {
                NixLib.logger().warning(file + " was rewritten, " + copy.getFileName() + " keeps it as it was.");
            }
        } catch (IOException e) {
            settled = before;
            throw new ConfigException("could not write " + file + " (" + e + ")", e);
        }
    }

    private void backUp(String current, String tag) {
        if (!options.hasSecrets()) {
            copyAside(tag);
            return;
        }
        try {
            YamlFiles.writeAtomically(YamlFiles.backup(file, tag), TemplateSync.hideSecrets(current, options));
        } catch (IOException e) {
            throw new ConfigException("could not back up " + file, e);
        }
    }

    private String copyBroken() {
        try {
            return options.hasSecrets() ? "" : "; a copy was saved as " + copyAside("broken").getFileName();
        } catch (ConfigException e) {
            return "";
        }
    }

    private Path copyAside(String tag) {
        Path target = YamlFiles.backup(file, tag);
        try {
            Files.copy(file, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new ConfigException("could not back up " + file, e);
        }
        return target;
    }

    private static Map<String, Object> copy(Map<String, Object> source) {
        Map<String, Object> out = new LinkedHashMap<>(source.size());
        source.forEach((key, value) -> out.put(key, copyValue(value)));
        return out;
    }

    private static Object copyValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<Object, Object> out = new LinkedHashMap<>(map.size());
            map.forEach((key, inner) -> out.put(key, copyValue(inner)));
            return out;
        }
        if (value instanceof List<?> list) {
            List<Object> out = new ArrayList<>(list.size());
            list.forEach(inner -> out.add(copyValue(inner)));
            return out;
        }
        return value;
    }
}
