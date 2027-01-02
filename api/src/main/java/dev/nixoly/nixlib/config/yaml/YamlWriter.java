package dev.nixoly.nixlib.config.yaml;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.reader.StreamReader;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class YamlWriter {

    private static final String INDENT = "  ";
    private static final Set<String> RESERVED_WORDS = Set.of(
            "true", "false", "yes", "no", "on", "off", "null", "y", "n");

    private final StringBuilder out = new StringBuilder();
    private final Map<String, List<String>> comments;
    private Yaml probe;

    private YamlWriter(Map<String, List<String>> comments) {
        this.comments = comments == null ? Map.of() : comments;
    }

    public static String write(Map<String, Object> root, Map<String, List<String>> comments) {
        YamlWriter w = new YamlWriter(comments);
        w.writeMap(root, "", 0, null);
        return w.out.toString();
    }

    private void writeMap(Map<?, ?> map, String pathPrefix, int depth, String firstLinePrefix) {
        String indent = INDENT.repeat(depth);
        boolean first = true;
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String key = String.valueOf(entry.getKey());
            Object value = entry.getValue();
            String fullPath = pathPrefix == null ? null : pathPrefix.isEmpty() ? key : pathPrefix + "." + key;

            List<String> commentLines = fullPath == null ? null : comments.get(fullPath);
            if (commentLines != null && !commentLines.isEmpty()) {
                if (!first && depth == 0) out.append('\n');
                for (String line : commentLines) {
                    out.append(indent).append("# ").append(line).append('\n');
                }
            }

            out.append(first && firstLinePrefix != null ? firstLinePrefix : indent)
                    .append(escapeKey(key)).append(':');
            first = false;

            if (value instanceof Map<?, ?> nested) {
                if (nested.isEmpty()) {
                    out.append(" {}\n");
                } else {
                    out.append('\n');
                    writeMap(nested, fullPath, depth + 1, null);
                }
            } else if (value instanceof Collection<?> col) {
                if (col.isEmpty()) {
                    out.append(" []\n");
                } else {
                    out.append('\n');
                    writeList(col, depth, null);
                }
            } else {
                out.append(' ').append(renderScalar(value, false)).append('\n');
            }
        }
    }

    private void writeList(Collection<?> col, int depth, String firstLinePrefix) {
        String itemIndent = INDENT.repeat(depth);
        boolean first = true;
        for (Object item : col) {
            String dash = (first && firstLinePrefix != null ? firstLinePrefix : itemIndent) + "- ";
            first = false;
            if (item instanceof Map<?, ?> nested && !nested.isEmpty()) {
                writeMap(nested, null, depth + 1, dash);
            } else if (item instanceof Collection<?> inner && !inner.isEmpty() && !allScalars(inner)) {
                writeList(inner, depth + 1, dash);
            } else {
                out.append(dash);
                if (item instanceof Map<?, ?>) {
                    out.append("{}");
                } else if (item instanceof Collection<?> inner) {
                    out.append(renderInlineList(inner));
                } else {
                    out.append(renderScalar(item, false));
                }
                out.append('\n');
            }
        }
    }

    private static boolean allScalars(Collection<?> col) {
        for (Object item : col) {
            if (item instanceof Map<?, ?> || item instanceof Collection<?>) return false;
        }
        return true;
    }

    private String renderInlineList(Collection<?> col) {
        StringBuilder sb = new StringBuilder("[");
        boolean first = true;
        for (Object item : col) {
            if (!first) sb.append(", ");
            sb.append(renderScalar(item, true));
            first = false;
        }
        sb.append(']');
        return sb.toString();
    }

    private String renderScalar(Object value, boolean flow) {
        if (value == null) return "null";
        if (value instanceof PlainScalar scalar) return scalar.text();
        if (value instanceof Double || value instanceof Float) {
            return renderFloating(((Number) value).doubleValue(), value.toString());
        }
        if (value instanceof Boolean || value instanceof Number) {
            return value.toString();
        }
        String s = value instanceof Enum<?> constant ? constant.name() : value.toString();
        return needsQuoting(s, flow) ? quote(s) : s;
    }

    private static String renderFloating(double d, String text) {
        if (Double.isNaN(d)) return ".nan";
        if (Double.isInfinite(d)) return d > 0 ? ".inf" : "-.inf";
        return text;
    }

    private boolean needsQuoting(String s, boolean flow) {
        if (s.isEmpty()) return true;
        if (s.codePoints().anyMatch(YamlWriter::needsEscape)) return true;
        if (isObviouslyPlain(s)) return false;
        return !readsBackAsPlain(s, flow);
    }

    private static boolean isObviouslyPlain(String s) {
        if (!Character.isLetter(s.charAt(0)) || s.charAt(s.length() - 1) == ' ') return false;
        for (int i = 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != ' ' && c != '_' && c != '-' && c != '.' && c != '/') {
                return false;
            }
        }
        return !RESERVED_WORDS.contains(s.toLowerCase(Locale.ROOT));
    }

    private boolean readsBackAsPlain(String s, boolean flow) {
        if (probe == null) {
            probe = new Yaml(new SafeConstructor(new LoaderOptions()));
        }
        Object parsed;
        try {
            parsed = probe.load(flow ? "[" + s + "]" : "k: " + s);
        } catch (YAMLException e) {
            return false;
        }
        Object scalar = null;
        if (flow && parsed instanceof List<?> list && list.size() == 1) {
            scalar = list.get(0);
        } else if (!flow && parsed instanceof Map<?, ?> map && map.size() == 1) {
            scalar = map.get("k");
        }
        return s.equals(scalar);
    }

    private static String quote(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        s.codePoints().forEach(c -> {
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '"' -> sb.append("\\\"");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\0' -> sb.append("\\0");
                default -> {
                    if (needsEscape(c)) {
                        sb.append(String.format(Locale.ROOT, c < 0x80 ? "\\x%02x" : "\\u%04x", c));
                    } else {
                        sb.appendCodePoint(c);
                    }
                }
            }
        });
        sb.append('"');
        return sb.toString();
    }

    private static boolean needsEscape(int c) {
        return c < 0x20 || c == 0x85 || c == 0x2028 || c == 0x2029 || c == 0xfeff || !StreamReader.isPrintable(c);
    }

    private static String escapeKey(String key) {
        if (!key.isEmpty() && isPlainKey(key)) return key;
        return quote(key);
    }

    private static boolean isPlainKey(String key) {
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '_' || (c == '-' && i > 0);
            if (!ok) return false;
        }
        return true;
    }
}
