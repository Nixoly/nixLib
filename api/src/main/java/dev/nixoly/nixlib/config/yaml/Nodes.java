package dev.nixoly.nixlib.config.yaml;

import java.util.LinkedHashMap;
import java.util.Map;

public final class Nodes {

    private Nodes() {}

    public static Object get(Map<String, Object> root, String path) {
        if (path.isEmpty()) {
            return root.get(path);
        }
        int end = trimmedEnd(path);
        Object cursor = root;
        int start = 0;
        while (start < end) {
            if (!(cursor instanceof Map<?, ?> map)) {
                return null;
            }
            int dot = path.indexOf('.', start);
            if (dot < 0 || dot > end) {
                dot = end;
            }
            cursor = map.get(segment(path, start, dot));
            if (cursor == null) return null;
            start = dot + 1;
        }
        return cursor;
    }

    @SuppressWarnings("unchecked")
    public static void set(Map<String, Object> root, String path, Object value) {
        String[] parts = path.split("\\.");
        Map<String, Object> cursor = root;
        for (int i = 0; i < parts.length - 1; i++) {
            Object next = cursor.get(parts[i]);
            if (!(next instanceof Map<?, ?>)) {
                next = new LinkedHashMap<String, Object>();
                cursor.put(parts[i], next);
            }
            cursor = (Map<String, Object>) next;
        }
        cursor.put(parts[parts.length - 1], value);
    }

    public static boolean contains(Map<String, Object> root, String path) {
        if (path.isEmpty()) {
            return root.containsKey(path);
        }
        int end = trimmedEnd(path);
        Object cursor = root;
        int start = 0;
        while (start < end) {
            if (!(cursor instanceof Map<?, ?> map)) return false;
            int dot = path.indexOf('.', start);
            if (dot < 0 || dot > end) {
                dot = end;
            }
            String key = segment(path, start, dot);
            if (!map.containsKey(key)) return false;
            cursor = map.get(key);
            start = dot + 1;
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    public static boolean remove(Map<String, Object> root, String path) {
        String[] parts = path.split("\\.");
        Map<String, Object> cursor = root;
        for (int i = 0; i < parts.length - 1; i++) {
            Object next = cursor.get(parts[i]);
            if (!(next instanceof Map<?, ?>)) return false;
            cursor = (Map<String, Object>) next;
        }
        String last = parts[parts.length - 1];
        if (!cursor.containsKey(last)) return false;
        cursor.remove(last);
        return true;
    }

    private static int trimmedEnd(String path) {
        int end = path.length();
        while (end > 0 && path.charAt(end - 1) == '.') {
            end--;
        }
        return end;
    }

    private static String segment(String path, int start, int end) {
        return start == 0 && end == path.length() ? path : path.substring(start, end);
    }
}
