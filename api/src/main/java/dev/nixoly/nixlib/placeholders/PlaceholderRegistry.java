package dev.nixoly.nixlib.placeholders;

import org.bukkit.OfflinePlayer;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

public final class PlaceholderRegistry {

    private final Map<String, Placeholder> handlers = new ConcurrentHashMap<>();
    private volatile List<Prefix> prefixes = List.of();

    public PlaceholderRegistry register(String key, Placeholder handler) {
        handlers.put(checked(key), handler);
        return this;
    }

    /** The handler gets the rest of the token as its argument, so {@code level_} answers {@code %level_mining%} with {@code mining}. */
    public synchronized PlaceholderRegistry registerPrefix(String prefix, Placeholder handler) {
        String wanted = checked(prefix);
        prefixes = Stream.concat(prefixes.stream().filter(known -> !known.text.equals(wanted)), Stream.of(new Prefix(wanted, handler)))
                .sorted(Comparator.comparingInt((Prefix known) -> known.text.length()).reversed())
                .toList();
        return this;
    }

    private static String checked(String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("placeholder key cannot be blank");
        }
        for (int i = 0; i < key.length(); i++) {
            if (!isKeyChar(key.charAt(i))) {
                throw new IllegalArgumentException("placeholder key may only use letters, digits, '_' and '-': " + key);
            }
        }
        return key.toLowerCase(Locale.ROOT);
    }

    public synchronized PlaceholderRegistry unregister(String key) {
        String wanted = key.toLowerCase(Locale.ROOT);
        handlers.remove(wanted);
        prefixes = prefixes.stream().filter(known -> !known.text.equals(wanted)).toList();
        return this;
    }

    public boolean has(String key) {
        return handlers.containsKey(key.toLowerCase(Locale.ROOT));
    }

    public String apply(OfflinePlayer player, String input) {
        if (input == null || handlers.isEmpty() && prefixes.isEmpty()) return input;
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
            } else {
                open = input.indexOf('%', open + 1);
                continue;
            }
            String resolved = resolve(player, input.substring(open + 1, close));
            if (resolved == null) {
                open = input.indexOf('%', close + 1);
                continue;
            }
            if (out == null) {
                out = new StringBuilder(length + 16);
            }
            out.append(input, copied, open).append(resolved);
            copied = close + 1;
            open = input.indexOf('%', copied);
        }
        if (out == null) {
            return input;
        }
        return out.append(input, copied, length).toString();
    }

    /** Answers one token written without percent signs, or returns {@code null} when nothing is registered for it. */
    public String resolve(OfflinePlayer player, String token) {
        int colon = token.indexOf(':');
        Placeholder handler = lookup(colon < 0 ? token : token.substring(0, colon));
        String argument = colon < 0 ? null : token.substring(colon + 1);
        if (handler == null) {
            for (Prefix prefix : prefixes) {
                int length = prefix.text.length();
                if (token.length() > length && token.regionMatches(true, 0, prefix.text, 0, length)) {
                    handler = prefix.handler;
                    argument = token.substring(length);
                    break;
                }
            }
        }
        if (handler == null) {
            return null;
        }
        String resolved = handler.resolve(player, argument);
        return resolved == null ? "" : resolved;
    }

    public int size() {
        return handlers.size() + prefixes.size();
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

    private record Prefix(String text, Placeholder handler) {
    }
}
