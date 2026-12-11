package dev.nixoly.nixlib.menu;

import java.util.Map;

public final class RequirementSpec {

    private final String type;
    private final String value;
    private final Map<?, ?> section;

    RequirementSpec(String type, String value, Map<?, ?> section) {
        this.type = type;
        this.value = value;
        this.section = section == null ? Map.of() : section;
    }

    public String type() {
        return type;
    }

    public String value() {
        return value;
    }

    public Map<?, ?> section() {
        return section;
    }

    public String string(String... keys) {
        for (String key : keys) {
            Object found = section.get(key);
            if (found != null) {
                return String.valueOf(found);
            }
        }
        return value;
    }

    public boolean flag(String key, boolean fallback) {
        Object found = section.get(key);
        return found == null ? fallback : Boolean.parseBoolean(String.valueOf(found).trim());
    }

    public String require(String... keys) {
        String found = string(keys);
        if (found == null || found.isBlank()) {
            throw new IllegalArgumentException("requirement '" + type + "' needs " + String.join(" or ", keys));
        }
        return found;
    }
}
