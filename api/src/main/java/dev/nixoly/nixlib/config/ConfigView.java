package dev.nixoly.nixlib.config;

import dev.nixoly.nixlib.config.yaml.Nodes;
import dev.nixoly.nixlib.utils.TimeUtils;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class ConfigView {

    private static final ConfigView EMPTY = new ConfigView(Map.of());

    private final Map<String, Object> data;

    public ConfigView(Map<String, Object> data) {
        this.data = Objects.requireNonNull(data, "data");
    }

    public static ConfigView empty() {
        return EMPTY;
    }

    public Map<String, Object> data() {
        return Collections.unmodifiableMap(data);
    }

    public Object get(String path) {
        return Nodes.get(data, path);
    }

    public boolean contains(String path) {
        return Nodes.contains(data, path);
    }

    public String getString(String path, String fallback) {
        Object raw = get(path);
        return raw == null ? fallback : String.valueOf(raw);
    }

    public boolean getBoolean(String path, boolean fallback) {
        Object raw = get(path);
        return raw instanceof Boolean value ? value : coerce(raw, Boolean.class, fallback);
    }

    public int getInt(String path, int fallback) {
        Object raw = get(path);
        return raw instanceof Integer value ? value : coerce(raw, Integer.class, fallback);
    }

    public long getLong(String path, long fallback) {
        Object raw = get(path);
        return raw instanceof Integer || raw instanceof Long ? ((Number) raw).longValue() : coerce(raw, Long.class, fallback);
    }

    public double getDouble(String path, double fallback) {
        Object raw = get(path);
        return raw instanceof Integer || raw instanceof Double ? ((Number) raw).doubleValue() : coerce(raw, Double.class, fallback);
    }

    public <E extends Enum<E>> E getEnum(String path, E fallback) {
        return coerce(get(path), fallback.getDeclaringClass(), fallback);
    }

    public Duration getDuration(String path, Duration fallback) {
        Object raw = get(path);
        if (raw == null) {
            return fallback;
        }
        Optional<Duration> written = raw instanceof Number ? Optional.empty() : TimeUtils.tryParse(String.valueOf(raw));
        return written.orElseGet(() -> TypeCoercion.coerce(raw, Double.class)
                .map(seconds -> Duration.ofMillis(Math.round((Double) seconds * 1000D)))
                .orElse(fallback));
    }

    public List<String> getStringList(String path) {
        Object raw = get(path);
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> list)) {
            return raw instanceof Map<?, ?> ? List.of() : List.of(String.valueOf(raw));
        }
        List<String> out = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item != null) {
                out.add(String.valueOf(item));
            }
        }
        return out;
    }

    public ConfigView section(String path) {
        Map<String, Object> map = asMap(get(path));
        return map == null ? EMPTY : new ConfigView(map);
    }

    public List<ConfigView> sections(String path) {
        if (!(get(path) instanceof List<?> list)) {
            return List.of();
        }
        List<ConfigView> out = new ArrayList<>(list.size());
        for (Object item : list) {
            Map<String, Object> map = asMap(item);
            if (map != null) {
                out.add(new ConfigView(map));
            }
        }
        return out;
    }

    public Set<String> keys() {
        return Collections.unmodifiableSet(data.keySet());
    }

    public Set<String> keys(String path) {
        return section(path).keys();
    }

    public boolean isEmpty() {
        return data.isEmpty();
    }

    private static <T> T coerce(Object raw, Class<T> type, T fallback) {
        return raw == null ? fallback : TypeCoercion.coerce(raw, type).map(type::cast).orElse(fallback);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object raw) {
        return raw instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
    }
}
