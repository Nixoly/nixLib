package dev.nixoly.nixlib.utils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class StringUtils {

    private StringUtils() {}

    public static boolean isNullOrEmpty(String s) {
        return s == null || s.isEmpty();
    }

    public static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    public static String orDefault(String value, String fallback) {
        return isBlank(value) ? fallback : value;
    }

    public static String capitalize(String s) {
        if (isNullOrEmpty(s)) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1).toLowerCase(Locale.ROOT);
    }

    public static String prettyEnum(Enum<?> value) {
        if (value == null) return "";
        String name = value.name();
        int end = name.length();
        while (end > 0 && name.charAt(end - 1) == '_') end--;
        StringBuilder sb = new StringBuilder(end);
        boolean wordStart = true;
        for (int i = 0; i < end; i++) {
            char c = name.charAt(i);
            sb.append(c == '_' ? ' ' : wordStart ? Character.toUpperCase(c) : Character.toLowerCase(c));
            wordStart = c == '_';
        }
        return sb.toString();
    }

    public static List<String> wrap(String text, int maxLineLength) {
        List<String> out = new ArrayList<>();
        if (isBlank(text)) {
            out.add("");
            return out;
        }
        StringBuilder line = new StringBuilder();
        int length = text.length();
        int i = 0;
        while (i < length) {
            while (i < length && isSpace(text.charAt(i))) i++;
            int start = i;
            while (i < length && !isSpace(text.charAt(i))) i++;
            if (start == i) break;
            if (line.length() > 0) {
                if (line.length() + 1 + i - start <= maxLineLength) {
                    line.append(' ');
                } else {
                    out.add(line.toString());
                    line.setLength(0);
                }
            }
            line.append(text, start, i);
        }
        if (line.length() > 0) out.add(line.toString());
        return out;
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c >= '\t' && c <= '\r';
    }

    public static String truncate(String s, int max, String ellipsis) {
        if (s == null) return null;
        if (s.length() <= max) return s;
        if (ellipsis == null) ellipsis = "";
        if (ellipsis.length() >= max) return start(s, Math.max(0, max));
        return start(s, max - ellipsis.length()) + ellipsis;
    }

    private static String start(String s, int length) {
        boolean splitsPair = length > 0 && Character.isSurrogatePair(s.charAt(length - 1), s.charAt(length));
        return s.substring(0, splitsPair ? length - 1 : length);
    }

    public static String join(Iterable<?> items, String separator) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (Object o : items) {
            if (!first) sb.append(separator);
            sb.append(o);
            first = false;
        }
        return sb.toString();
    }
}
