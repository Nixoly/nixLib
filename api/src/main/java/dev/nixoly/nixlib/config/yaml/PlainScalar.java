package dev.nixoly.nixlib.config.yaml;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record PlainScalar(Object value, String text) {

    public static Object resolve(Object node, Object sample) {
        if (node instanceof PlainScalar scalar) {
            return sample instanceof String && !(scalar.value instanceof Boolean) ? scalar.text : scalar.value;
        }
        if (node instanceof Map<?, ?> map) {
            Map<Object, Object> out = new LinkedHashMap<>(map.size() * 2);
            map.forEach((key, value) -> out.put(key,
                    resolve(value, sample instanceof Map<?, ?> samples ? samples.get(key) : null)));
            return out;
        }
        if (node instanceof List<?> list) {
            Object first = sample instanceof List<?> samples && !samples.isEmpty() ? samples.get(0) : null;
            List<Object> out = new ArrayList<>(list.size());
            list.forEach(item -> out.add(resolve(item, first)));
            return out;
        }
        return node;
    }

    @Override
    public String toString() {
        return text;
    }
}
