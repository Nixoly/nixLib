package dev.nixoly.nixlib.menu;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

record ActionLine(String token, String argument) {

    private static final ActionLine TOKENLESS = new ActionLine(null, "");

    static ActionLine parse(String line) {
        String trimmed = line.trim();
        if (trimmed.isEmpty() || trimmed.charAt(0) != '[') {
            return TOKENLESS;
        }
        int end = trimmed.indexOf(']');
        return end < 1 ? TOKENLESS : new ActionLine(normalize(trimmed.substring(1, end)), trimmed.substring(end + 1));
    }

    static List<ActionLine> parseAll(List<String> lines) {
        List<ActionLine> out = new ArrayList<>(lines.size());
        for (String line : lines) {
            out.add(parse(line));
        }
        return List.copyOf(out);
    }

    static String normalize(String token) {
        return token.trim().toLowerCase(Locale.ROOT).replace("[", "").replace("]", "");
    }
}
