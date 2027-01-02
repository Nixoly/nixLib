package dev.nixoly.nixlib.config;

import dev.nixoly.nixlib.config.annotations.ConfigVersion;
import dev.nixoly.nixlib.config.migration.MigrationRegistry;
import dev.nixoly.nixlib.config.validation.ValidationException;
import dev.nixoly.nixlib.config.validation.Validators;
import dev.nixoly.nixlib.config.yaml.Nodes;
import dev.nixoly.nixlib.config.yaml.YamlFiles;
import dev.nixoly.nixlib.config.yaml.YamlReader;
import dev.nixoly.nixlib.config.yaml.YamlWriter;
import dev.nixoly.nixlib.NixLib;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;

public abstract class Config {

    private final List<ConfigField> fields;
    private final int declaredVersion;
    private final String versionKey;
    private final MigrationRegistry migrations = new MigrationRegistry();

    private Path file;
    private final List<String> warnings = new ArrayList<>();
    private volatile long settled;
    private final Object writing = new Object();
    private long snapshots;
    private long newestWritten;

    protected Config() {
        this.fields = ConfigField.scan(getClass());
        ConfigVersion ver = getClass().getAnnotation(ConfigVersion.class);
        this.declaredVersion = ver == null ? 1 : ver.value();
        this.versionKey = ver == null ? "config-version" : ver.key();
        registerMigrations(migrations);
    }

    protected void registerMigrations(MigrationRegistry registry) {}

    public final int version() {
        return declaredVersion;
    }

    public final List<String> warnings() {
        return List.copyOf(warnings);
    }

    public final Path file() {
        return file;
    }

    final long settledChecksum() {
        return settled;
    }

    public final void load(Path file) {
        Loaded loaded = read(file);
        Snapshot applied = apply(file, loaded);
        if (differs(loaded.text(), applied.text())) {
            write(applied);
        }
    }

    public final CompletableFuture<Void> loadAsync(Path file) {
        return loadAsync(file, null);
    }

    final CompletableFuture<Void> loadAsync(Path file, Runnable afterApply) {
        Executor io = ioExecutor();
        return CompletableFuture.supplyAsync(() -> read(file), io)
                .thenApplyAsync(loaded -> {
                    Snapshot applied = apply(file, loaded);
                    if (afterApply != null) {
                        afterApply.run();
                    }
                    return new WriteBack(loaded.text(), applied);
                }, applyExecutor())
                .thenAcceptAsync(this::writeBack, io);
    }

    public final CompletableFuture<Void> reloadAsync() {
        if (file == null) {
            return CompletableFuture.failedFuture(new ConfigException("no file bound; call load(path) first"));
        }
        return loadAsync(file);
    }

    public final CompletableFuture<Void> saveAsync() {
        if (file == null) {
            return CompletableFuture.failedFuture(new ConfigException("no file bound; call load(path) first"));
        }
        Snapshot now = snapshot();
        return CompletableFuture.runAsync(() -> write(now), ioExecutor());
    }

    private void writeBack(WriteBack change) {
        if (!differs(change.source(), change.applied().text())) {
            return;
        }
        synchronized (writing) {
            if (Objects.equals(YamlFiles.readOrNull(file), change.source())) {
                write(change.applied());
            }
        }
    }

    private static boolean differs(String source, String dump) {
        return source == null || !YamlFiles.sameContent(source, dump)
                && !sameValue(YamlReader.read(source), YamlReader.read(dump));
    }

    private static boolean sameValue(Object left, Object right) {
        if (left instanceof Map<?, ?> a && right instanceof Map<?, ?> b) {
            return a.keySet().equals(b.keySet())
                    && a.entrySet().stream().allMatch(entry -> sameValue(entry.getValue(), b.get(entry.getKey())));
        }
        if (left instanceof Number a && right instanceof Number b) {
            return a.doubleValue() == b.doubleValue();
        }
        return Objects.equals(left, right);
    }

    private static Loaded read(Path file) {
        try {
            if (!Files.exists(file)) {
                return new Loaded(null, null);
            }
            String text = Files.readString(file, StandardCharsets.UTF_8);
            return new Loaded(text, parse(file.toString(), new StringReader(text)));
        } catch (IOException e) {
            throw new ConfigException("failed to load " + file, e);
        }
    }

    private Snapshot apply(Path file, Loaded loaded) {
        this.file = file;
        if (loaded.text() == null) {
            warnings.clear();
            onLoad();
        } else {
            applyData(loaded.data());
            settled = YamlFiles.checksum(loaded.text());
        }
        return snapshot();
    }

    private synchronized Snapshot snapshot() {
        return new Snapshot(++snapshots, dump());
    }

    private static Executor ioExecutor() {
        return NixLib.isBootstrapped() ? NixLib.get().io() : ForkJoinPool.commonPool();
    }

    private static Executor applyExecutor() {
        return NixLib.isBootstrapped() ? NixLib.get().scheduler().globalExecutor() : Runnable::run;
    }

    private record Loaded(String text, Map<String, Object> data) {
    }

    private record WriteBack(String source, Snapshot applied) {
    }

    private record Snapshot(long number, String text) {
    }

    public final void loadFromString(String text) {
        applyData(parse("yaml string", new StringReader(text)));
    }

    public final void loadFromReader(Reader reader) {
        applyData(parse("yaml reader", reader));
    }

    private static Map<String, Object> parse(String source, Reader reader) {
        try {
            return YamlReader.read(reader);
        } catch (YAMLException | IllegalStateException e) {
            throw new ConfigException("invalid yaml in " + source + ": " + e.getMessage(), e);
        }
    }

    private void applyData(Map<String, Object> data) {
        warnings.clear();
        int fileVersion = readVersion(data);
        if (fileVersion < declaredVersion) {
            migrations.apply(fileVersion, declaredVersion, data);
            data.put(versionKey, declaredVersion);
        } else if (fileVersion > declaredVersion) {
            warnings.add("config file is newer (v" + fileVersion + ") than expected (v" + declaredVersion + "); reading anyway");
        }

        for (ConfigField field : fields) {
            Object raw = Nodes.get(data, field.path);
            if (raw == null) {
                warnings.add("missing key: " + field.path + " (using default)");
                continue;
            }
            applyField(field, raw);
        }
        onLoad();
    }

    private void applyField(ConfigField field, Object raw) {
        Class<?> type = field.field.getType();
        var coerced = TypeCoercion.coerce(raw, field.field.getGenericType());
        if (coerced.isEmpty()) {
            warnings.add("type mismatch at " + field.path + ": expected " + type.getSimpleName()
                    + " but got " + raw.getClass().getSimpleName() + " (using default)");
            return;
        }
        Object value = coerced.get();
        try {
            Validators.validate(field.field, value);
        } catch (ValidationException ex) {
            warnings.add("validation failed at " + field.path + ": " + ex.getMessage() + " (using default)");
            return;
        }
        field.write(this, value);
    }

    private int readVersion(Map<String, Object> data) {
        Object v = data.get(versionKey);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return declaredVersion;
    }

    public final void save() {
        if (file == null) throw new ConfigException("no file bound; call load(path) first");
        write(snapshot());
    }

    private void write(Snapshot snapshot) {
        synchronized (writing) {
            if (snapshot.number() < newestWritten) {
                return;
            }
            long before = settled;
            settled = YamlFiles.checksum(snapshot.text());
            try {
                YamlFiles.writeAtomically(file, snapshot.text());
                newestWritten = snapshot.number();
            } catch (IOException e) {
                settled = before;
                throw new ConfigException("failed to save " + file + " (" + e + ")", e);
            }
        }
    }

    public final String dump() {
        LinkedHashMap<String, Object> root = new LinkedHashMap<>();
        LinkedHashMap<String, List<String>> comments = new LinkedHashMap<>();
        root.put(versionKey, declaredVersion);
        comments.put(versionKey, List.of("Schema version for this file. Do not edit by hand."));
        for (ConfigField field : fields) {
            Nodes.set(root, field.path, field.read(this));
            if (!field.comments.isEmpty()) {
                comments.put(field.path, field.comments);
            }
        }
        return YamlWriter.write(root, comments);
    }

    public final void reload() {
        if (file == null) throw new ConfigException("no file bound; call load(path) first");
        load(file);
    }

    protected void onLoad() {}
}
