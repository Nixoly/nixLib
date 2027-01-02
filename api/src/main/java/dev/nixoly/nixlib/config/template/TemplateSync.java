package dev.nixoly.nixlib.config.template;

import dev.nixoly.nixlib.config.ConfigException;
import dev.nixoly.nixlib.config.yaml.PlainScalar;
import dev.nixoly.nixlib.config.yaml.YamlFiles;
import dev.nixoly.nixlib.config.yaml.YamlReader;
import dev.nixoly.nixlib.config.yaml.YamlWriter;
import dev.nixoly.nixlib.version.SemanticVersion;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class TemplateSync {

    private TemplateSync() {}

    public static SyncResult synchronize(String templateYaml, String userYaml, SyncOptions options) {
        SyncOptions opts = options == null ? SyncOptions.create() : options;
        if (templateYaml == null) {
            throw new ConfigException("template yaml is null");
        }

        Map<String, Object> template = parse("template", templateYaml, opts);
        Map<String, Object> current = parse("user config", userYaml, opts);
        Map<String, Object> user = current;

        SemanticVersion templateVersion = readVersion(template, opts.versionKey());
        SemanticVersion userVersion = readVersion(user, opts.versionKey());
        String migrated = userYaml == null || userYaml.isBlank() ? userYaml : opts.migrated(userYaml, templateYaml);
        if (!Objects.equals(userYaml, migrated)) {
            user = parse("migrated user config", migrated, opts);
        }

        Map<String, Object> merged = mergeMap(template, user, "", opts);
        merged.put(opts.versionKey(), templateVersion.toString());
        if (opts.shouldVersionKeyLast()) {
            merged = withVersionKeyLast(merged, opts.versionKey());
        }

        Map<String, List<String>> comments = CommentScanner.extract(templateYaml);
        String mergedYaml = YamlWriter.write(merged, comments);

        boolean changed = userYaml == null
                || !userVersion.equals(templateVersion)
                || !sameValues(merged, current, opts.versionKey())
                || opts.shouldMergeDuplicateKeys() && hasDuplicateKeys(userYaml);
        if (changed && userYaml != null && opts.hasSecrets() && !userVersion.isOlderThan(templateVersion)
                && !YamlFiles.keepsValues(migrated, mergedYaml, opts.versionKey())) {
            opts.warn("the file stays as it is until that is fixed, because no copy may hold its secrets");
            changed = false;
        }
        Map<String, Object> data = asStringMap((Map<?, ?>) PlainScalar.resolve(merged, template));
        return new SyncResult(mergedYaml, data, changed, templateVersion, userVersion);
    }

    private static boolean sameValues(Map<String, Object> merged, Map<String, Object> current, String versionKey) {
        Map<String, Object> left = new HashMap<>(merged);
        Map<String, Object> right = new HashMap<>(current);
        left.remove(versionKey);
        right.remove(versionKey);
        return left.equals(right);
    }

    private static boolean hasDuplicateKeys(String yaml) {
        try {
            YamlReader.read(yaml);
            return false;
        } catch (YAMLException e) {
            return true;
        }
    }

    /** The same yaml with every {@link SyncOptions#secret} value replaced, for copies that may be shared. */
    public static String hideSecrets(String yaml, SyncOptions options) {
        Map<String, Object> data = parse("user config", yaml, options);
        hideSecrets(data, "", options);
        return YamlWriter.write(data, CommentScanner.extract(yaml));
    }

    @SuppressWarnings("unchecked")
    private static void hideSecrets(Map<?, ?> section, String prefix, SyncOptions options) {
        for (Map.Entry<Object, Object> entry : ((Map<Object, Object>) section).entrySet()) {
            String path = prefix + entry.getKey();
            if (options.isSecret(path)) {
                entry.setValue("hidden");
            } else if (entry.getValue() instanceof Map<?, ?> child) {
                hideSecrets(child, path + ".", options);
            }
        }
    }

    private static Map<String, Object> parse(String source, String yaml, SyncOptions options) {
        try {
            return YamlReader.readAsWritten(yaml, options.shouldMergeDuplicateKeys());
        } catch (YAMLException | IllegalStateException e) {
            throw new ConfigException("invalid yaml in " + source + ": " + e.getMessage(), e);
        }
    }

    public static SyncResult synchronizeFile(InputStream templateStream, Path userFile, SyncOptions options) {
        if (templateStream == null) {
            throw new ConfigException("template stream is null");
        }
        SyncOptions opts = options == null ? SyncOptions.create() : options;
        String templateText = readAll(templateStream);
        String userText = null;
        try {
            if (userFile != null && Files.exists(userFile)) {
                userText = Files.readString(userFile, StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            throw new ConfigException("failed to read user file " + userFile, e);
        }

        SyncResult result;
        try {
            result = synchronize(templateText, userText, opts);
        } catch (ConfigException e) {
            throw new ConfigException(userFile + ": " + e.getMessage(), e);
        }

        if (userFile != null && (userText == null || result.changed())) {
            try {
                Path copy = YamlFiles.rewrite(userFile, opts.hasSecrets() ? null : userText, result.mergedYaml(), opts.versionKey());
                if (copy != null) {
                    opts.warn("the file was rewritten, " + copy.getFileName() + " keeps it as it was");
                }
            } catch (IOException e) {
                throw new ConfigException("failed to write merged config to " + userFile, e);
            }
        }
        return result;
    }

    private static String readAll(InputStream in) {
        try (Reader reader = new java.io.InputStreamReader(in, StandardCharsets.UTF_8)) {
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[4096];
            int n;
            while ((n = reader.read(buf)) != -1) {
                sb.append(buf, 0, n);
            }
            return sb.toString();
        } catch (IOException e) {
            throw new ConfigException("failed to read template stream", e);
        }
    }

    private static Map<String, Object> withVersionKeyLast(Map<String, Object> merged, String versionKey) {
        if (!merged.containsKey(versionKey)) {
            return merged;
        }
        Object version = merged.remove(versionKey);
        LinkedHashMap<String, Object> ordered = new LinkedHashMap<>(merged.size() + 1);
        ordered.putAll(merged);
        ordered.put(versionKey, version);
        return ordered;
    }

    private static SemanticVersion readVersion(Map<String, Object> data, String key) {
        Object raw = data.get(key);
        if (raw == null) return SemanticVersion.ZERO;
        return SemanticVersion.parseOr(String.valueOf(raw), SemanticVersion.ZERO);
    }

    private static Map<String, Object> mergeMap(Map<String, Object> template, Map<String, Object> user,
                                                String prefix, SyncOptions opts) {
        boolean freeform = opts.isFreeform(prefix);

        if (freeform) {
            LinkedHashMap<String, Object> kept = new LinkedHashMap<>(user.size());
            for (Map.Entry<String, Object> entry : user.entrySet()) {
                String key = entry.getKey();
                if (prefix.isEmpty() && key.equals(opts.versionKey())) {
                    continue;
                }
                String path = prefix.isEmpty() ? key : prefix + "." + key;
                Object userValue = entry.getValue();
                Object templateValue = template.get(key);
                if (templateValue instanceof Map<?, ?> templateMap && userValue instanceof Map<?, ?> userMap) {
                    kept.put(key, mergeMap(asStringMap(templateMap), asStringMap(userMap), path, opts));
                } else {
                    kept.put(key, userValue);
                }
            }
            return kept;
        }

        LinkedHashMap<String, Object> out = new LinkedHashMap<>(template.size());

        for (Map.Entry<String, Object> entry : template.entrySet()) {
            String key = entry.getKey();
            if (prefix.isEmpty() && key.equals(opts.versionKey())) {
                continue;
            }
            String path = prefix.isEmpty() ? key : prefix + "." + key;
            Object templateValue = entry.getValue();

            if (!user.containsKey(key)) {
                if (freeform) {
                    continue;
                }
                out.put(key, deepCopy(templateValue));
                continue;
            }

            Object userValue = user.get(key);

            if (templateValue == null) {
                out.put(key, userValue);
                continue;
            }

            if (templateValue instanceof Map<?, ?> templateMap) {
                if (userValue instanceof Map<?, ?> userMap) {
                    out.put(key, mergeMap(asStringMap(templateMap), asStringMap(userMap), path, opts));
                } else if (freeform) {
                    out.put(key, userValue);
                } else {
                    opts.warn("type mismatch at " + path + ": expected map, using template default");
                    out.put(key, deepCopy(templateValue));
                }
                continue;
            }

            if (templateValue instanceof Collection<?> templateList) {
                if (userValue == null) {
                    out.put(key, freeform ? null : deepCopyList(templateList));
                } else if (userValue instanceof Collection<?> userList) {
                    out.put(key, new ArrayList<>(userList));
                } else if (freeform) {
                    out.put(key, userValue);
                } else {
                    opts.warn("type mismatch at " + path + ": expected list, using template default");
                    out.put(key, deepCopyList(templateList));
                }
                continue;
            }

            if (userValue instanceof Map<?, ?> || userValue instanceof Collection<?>) {
                if (freeform) {
                    out.put(key, userValue);
                } else {
                    opts.warn("type mismatch at " + path + ": expected scalar, using template default");
                    out.put(key, deepCopy(templateValue));
                }
                continue;
            }

            out.put(key, userValue);
        }

        boolean keepUnknown = !opts.shouldDropUnknown() || freeform
                || (opts.freeformRoot() && prefix.isEmpty());
        if (keepUnknown) {
            for (Map.Entry<String, Object> entry : user.entrySet()) {
                String userKey = entry.getKey();
                if (userKey.equals(opts.versionKey())) {
                    continue;
                }
                if (!template.containsKey(userKey)) {
                    out.put(userKey, entry.getValue());
                }
            }
        } else {
            for (String userKey : user.keySet()) {
                if (userKey.equals(opts.versionKey()) || template.containsKey(userKey)) {
                    continue;
                }
                String name = user.get(userKey) == null ? userKey.split(":", 2)[0] : userKey;
                opts.warn("dropping unknown key: " + (prefix.isEmpty() ? name : prefix + "." + name));
            }
        }

        return out;
    }

    @SuppressWarnings("unchecked")
    private static Object deepCopy(Object value) {
        if (value instanceof Map<?, ?> map) {
            LinkedHashMap<String, Object> copy = new LinkedHashMap<>(map.size());
            for (Map.Entry<?, ?> e : map.entrySet()) {
                copy.put(String.valueOf(e.getKey()), deepCopy(e.getValue()));
            }
            return copy;
        }
        if (value instanceof Collection<?> col) {
            return deepCopyList(col);
        }
        return value;
    }

    private static List<Object> deepCopyList(Collection<?> col) {
        ArrayList<Object> copy = new ArrayList<>(col.size());
        for (Object item : col) {
            copy.add(deepCopy(item));
        }
        return copy;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asStringMap(Map<?, ?> map) {
        LinkedHashMap<String, Object> out = new LinkedHashMap<>(map.size());
        for (Map.Entry<?, ?> e : map.entrySet()) {
            out.put(String.valueOf(e.getKey()), e.getValue());
        }
        return out;
    }
}
