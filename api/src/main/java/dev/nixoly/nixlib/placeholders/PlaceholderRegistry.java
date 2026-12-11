package dev.nixoly.nixlib.placeholders;

import org.bukkit.OfflinePlayer;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class PlaceholderRegistry {

    private final Map<String, Placeholder> handlers = new ConcurrentHashMap<>();

    public PlaceholderRegistry register(String key, Placeholder handler) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("placeholder key cannot be blank");
        }
        for (int i = 0; i < key.length(); i++) {
            if (!isKeyChar(key.charAt(i))) {
                throw new IllegalArgumentException("placeholder key may only use letters, digits, '_' and '-': " + key);
            }
        }
        handlers.put(key.toLowerCase(Locale.ROOT), handler);
        return this;
    }

    public PlaceholderRegistry unregister(String key) {
        handlers.remove(key.toLowerCase(Locale.ROOT));
        return this;
    }

    public boolean has(String key) {
        return handlers.containsKey(key.toLowerCase(Locale.ROOT));
    }

    public String apply(OfflinePlayer player, String input) {
        if (input == null || handlers.isEmpty()) return input;
        int open = input.indexOf('%');
        if (open < 0) return input;
        StringBuilder out = null;
        int copied = 0;
        int length = input.length();
        while (open >= 0 && open < length - 1) {
            int keyEnd = open + 1;
            while (keyEnd < length && isKeyChar(input.charAt(keyEnd))) {
                keyEnd++;
            }
            if (keyEnd == open + 1 || keyEnd >= length) {
                open = input.indexOf('%', open + 1);
                continue;
            }
            char after = input.charAt(keyEnd);
            int close;
            String argument = null;
            if (after == '%') {
                close = keyEnd;
            } else if (after == ':') {
                close = input.indexOf('%', keyEnd + 1);
                if (close < 0) {
                    break;
                }
                if (close == keyEnd + 1) {
                    open = input.indexOf('%', open + 1);
                    continue;
                }
                argument = input.substring(keyEnd + 1, close);
            } else {
                open = input.indexOf('%', open + 1);
                continue;
            }
            Placeholder handler = lookup(input.substring(open + 1, keyEnd));
            if (handler == null) {
                open = input.indexOf('%', close + 1);
                continue;
            }
            if (out == null) {
                out = new StringBuilder(length + 16);
            }
            String resolved = handler.resolve(player, argument);
            out.append(input, copied, open).append(resolved == null ? "" : resolved);
            copied = close + 1;
            open = input.indexOf('%', copied);
        }
        if (out == null) {
            return input;
        }
        return out.append(input, copied, length).toString();
    }

    public int size() {
        return handlers.size();
    }

    private Placeholder lookup(String key) {
        Placeholder handler = handlers.get(key);
        if (handler != null) {
            return handler;
        }
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                return handlers.get(key.toLowerCase(Locale.ROOT));
            }
        }
        return null;
    }

    private static boolean isKeyChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_' || c == '-';
    }
}
