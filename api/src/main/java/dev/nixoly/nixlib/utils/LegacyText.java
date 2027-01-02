package dev.nixoly.nixlib.utils;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

final class LegacyText {

    private static final String CODES = "0123456789abcdefklmno";
    private static final Component[] TAGS = {
            tag(NamedTextColor.BLACK), tag(NamedTextColor.DARK_BLUE), tag(NamedTextColor.DARK_GREEN),
            tag(NamedTextColor.DARK_AQUA), tag(NamedTextColor.DARK_RED), tag(NamedTextColor.DARK_PURPLE),
            tag(NamedTextColor.GOLD), tag(NamedTextColor.GRAY), tag(NamedTextColor.DARK_GRAY), tag(NamedTextColor.BLUE),
            tag(NamedTextColor.GREEN), tag(NamedTextColor.AQUA), tag(NamedTextColor.RED),
            tag(NamedTextColor.LIGHT_PURPLE), tag(NamedTextColor.YELLOW), tag(NamedTextColor.WHITE),
            tag(TextDecoration.OBFUSCATED), tag(TextDecoration.BOLD), tag(TextDecoration.STRIKETHROUGH),
            tag(TextDecoration.UNDERLINED), tag(TextDecoration.ITALIC)
    };
    private static final String[] TAG_NAMES = {
            "<black>", "<dark_blue>", "<dark_green>", "<dark_aqua>", "<dark_red>", "<dark_purple>", "<gold>", "<gray>",
            "<dark_gray>", "<blue>", "<green>", "<aqua>", "<red>", "<light_purple>", "<yellow>", "<white>",
            "<obfuscated>", "<bold>", "<strikethrough>", "<underlined>", "<italic>"
    };
    private static final Component RESET = Component.text("reset");
    private static final int MAX_NESTING = 200;
    private static final Pattern OPEN_SECTIONS = Pattern.compile("\u00a7+(?=<|$)");

    private LegacyText() {
    }

    static boolean handles(String input) {
        return input.indexOf('<') < 0 && input.indexOf('\\') < 0;
    }

    static Component parse(String input) {
        String codes = ampersands(input);
        List<Component> tokens = new ArrayList<>();
        int length = input.length();
        int textStart = 0;
        int nesting = 0;
        int i = codes.indexOf('&');
        while (i >= 0 && i < length - 1) {
            int end = i + 2;
            Component token = null;
            char code = lower(codes.charAt(i + 1));
            if (code == '#') {
                int rgb = hex(codes, i + 2, 1);
                if (rgb >= 0) {
                    token = tag(TextColor.color(rgb));
                    end = i + 8;
                }
            } else if (code == 'x') {
                int rgb = hex(codes, i + 3, 2);
                if (rgb >= 0) {
                    token = tag(TextColor.color(rgb));
                    end = i + 14;
                }
            } else if (code == 'r') {
                token = RESET;
            } else {
                int index = CODES.indexOf(code);
                token = index < 0 ? null : TAGS[index];
            }
            if (token == null) {
                i = codes.indexOf('&', i + 1);
                continue;
            }
            if (i > textStart) {
                tokens.add(Component.text(input.substring(textStart, i)));
            }
            if (token == RESET) {
                nesting = 0;
            } else if (++nesting > MAX_NESTING) {
                Component open = openStyle(tokens);
                tokens.add(RESET);
                tokens.add(open);
                nesting = 2;
            }
            tokens.add(token);
            textStart = end;
            i = codes.indexOf('&', end);
        }
        if (tokens.isEmpty()) {
            return Component.text(input);
        }
        if (textStart < length) {
            tokens.add(Component.text(input.substring(textStart)));
        }
        return nest(tokens);
    }

    static String toMiniMessage(String input) {
        return toMiniMessage(input, ampersands(input));
    }

    static String template(String input) {
        return dropOpenSections(toMiniMessage(input));
    }

    static String sectionsToMiniMessage(String input) {
        return dropOpenSections(toMiniMessage(input, ampersands(input.replace('&', ' '))));
    }

    private static String dropOpenSections(String input) {
        return input.indexOf('\u00a7') < 0 ? input : OPEN_SECTIONS.matcher(input).replaceAll("");
    }

    private static String toMiniMessage(String input, String codes) {
        int length = input.length();
        StringBuilder out = null;
        int copied = 0;
        int i = codes.indexOf('&');
        while (i >= 0 && i < length - 1) {
            char code = lower(codes.charAt(i + 1));
            int index = CODES.indexOf(code);
            int step = code == '#' ? 1 : code == 'x' ? 2 : 0;
            int digits = i + 1 + step;
            if (index < 0 && code != 'r' && (step == 0 || hex(codes, digits, step) < 0)) {
                i = codes.indexOf('&', i + 1);
                continue;
            }
            if (out == null) {
                out = new StringBuilder(length + 32);
            }
            out.append(input, copied, i);
            if (step > 0) {
                out.append("<#");
                for (int n = 0; n < 6; n++) {
                    out.append(input.charAt(digits + n * step));
                }
                out.append('>');
                copied = digits + 6 * step - step + 1;
            } else {
                out.append(index < 0 ? "<reset>" : TAG_NAMES[index]);
                copied = i + 2;
            }
            i = codes.indexOf('&', copied);
        }
        return out == null ? input : out.append(input, copied, length).toString();
    }

    private static String ampersands(String input) {
        return input.indexOf('\u00a7') < 0 ? input : input.replace("\u00a7\u212a", "&k").replace('\u00a7', '&');
    }

    static String spreadHex(String input) {
        StringBuilder out = null;
        int copied = 0;
        int i = input.indexOf("&#");
        while (i >= 0) {
            if (hex(input, i + 2, 1) < 0) {
                i = input.indexOf("&#", i + 2);
                continue;
            }
            if (out == null) {
                out = new StringBuilder(input.length() + 24);
            }
            out.append(input, copied, i).append("&x");
            for (int n = i + 2; n < i + 8; n++) {
                out.append('&').append(lower(input.charAt(n)));
            }
            copied = i + 8;
            i = input.indexOf("&#", copied);
        }
        return out == null ? input : out.append(input, copied, input.length()).toString();
    }

    private static Component openStyle(List<Component> tokens) {
        Style style = Style.empty();
        for (int i = tokens.size() - 1; i >= 0 && tokens.get(i) != RESET; i--) {
            style = style.merge(tokens.get(i).style(), Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
        }
        return Component.text("", style);
    }

    private static Component nest(List<Component> tokens) {
        List<Component> reversed = new ArrayList<>(2);
        int sinceReset = 0;
        for (int i = tokens.size() - 1; i >= 0; i--) {
            Component token = tokens.get(i);
            if (token == RESET) {
                sinceReset = reversed.size();
            } else if (token.style().isEmpty()) {
                reversed.add(token);
            } else {
                List<Component> inner = reversed.subList(sinceReset, reversed.size());
                Collections.reverse(inner);
                Component node = token.children(inner);
                inner.clear();
                reversed.add(node);
            }
        }
        Collections.reverse(reversed);
        return Component.empty().children(reversed).compact();
    }

    private static int hex(String input, int from, int step) {
        if (from + 5 * step >= input.length()) {
            return -1;
        }
        int rgb = 0;
        for (int i = 0; i < 6; i++) {
            int at = from + i * step;
            char c = lower(input.charAt(at));
            int digit = c >= '0' && c <= '9' ? c - '0' : c >= 'a' && c <= 'f' ? c - 'a' + 10 : -1;
            if (digit < 0 || (step == 2 && input.charAt(at - 1) != '&')) {
                return -1;
            }
            rgb = rgb << 4 | digit;
        }
        return rgb;
    }

    private static char lower(char c) {
        return c >= 'A' && c <= 'Z' ? (char) (c + 32) : c;
    }

    private static Component tag(TextColor color) {
        return Component.text("", color);
    }

    private static Component tag(TextDecoration decoration) {
        return Component.text("", Style.style(decoration));
    }
}
