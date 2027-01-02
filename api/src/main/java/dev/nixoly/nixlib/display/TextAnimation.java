package dev.nixoly.nixlib.display;

import dev.nixoly.nixlib.utils.ColorUtils;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class TextAnimation {

    private final Component[] frames;
    private final int[] ends;
    private final int cycle;

    private TextAnimation(List<Component> frames, List<Integer> durations) {
        if (frames.isEmpty()) {
            throw new IllegalArgumentException("an animation needs at least one frame");
        }
        this.frames = frames.toArray(new Component[0]);
        this.ends = new int[durations.size()];
        int total = 0;
        for (int i = 0; i < ends.length; i++) {
            total = (int) Math.min(Integer.MAX_VALUE, (long) total + Math.max(1, durations.get(i)));
            ends[i] = total;
        }
        this.cycle = total;
    }

    public static TextAnimation frames(int ticksPerFrame, String... frames) {
        return frames(ticksPerFrame, List.of(frames));
    }

    public static TextAnimation frames(int ticksPerFrame, List<String> frames) {
        List<Component> out = new ArrayList<>(frames.size());
        List<Integer> durations = new ArrayList<>(frames.size());
        for (String frame : frames) {
            out.add(ColorUtils.translate(frame));
            durations.add(ticksPerFrame);
        }
        return new TextAnimation(out, durations);
    }

    public static TextAnimation typewriter(String text, int ticksPerChar, int holdTicks) {
        Objects.requireNonNull(text, "text");
        List<Component> out = new ArrayList<>();
        List<Integer> durations = new ArrayList<>();
        int visible = visibleLength(text);
        for (int n = 1; n <= visible; n++) {
            out.add(ColorUtils.translate(prefix(text, n)));
            durations.add(n == visible ? Math.max(1, holdTicks) : ticksPerChar);
        }
        if (out.isEmpty()) {
            out.add(Component.empty());
            durations.add(Math.max(1, holdTicks));
        }
        return new TextAnimation(out, durations);
    }

    public static TextAnimation blink(String text, int onTicks, int offTicks) {
        return new TextAnimation(List.of(ColorUtils.translate(text), Component.empty()), List.of(onTicks, offTicks));
    }

    public static TextAnimation gradientScroll(String text, TextColor from, TextColor to, int ticksPerStep) {
        Component source = ColorUtils.translate(text);
        String plain = ColorUtils.stripColor(source);
        Style base = leadingDecorations(source, Style.empty());
        int length = Math.max(1, plain.length());
        List<Component> out = new ArrayList<>(length);
        List<Integer> durations = new ArrayList<>(length);
        TextColor[] colors = new TextColor[plain.length()];
        for (int shift = 0; shift < length; shift++) {
            for (int i = 0; i < colors.length; i++) {
                double phase = ((i + shift) % length) / (double) length;
                colors[i] = lerp(from, to, phase < 0.5 ? phase * 2 : (1 - phase) * 2);
            }
            out.add(paint(plain, base, colors));
            durations.add(ticksPerStep);
        }
        return new TextAnimation(out, durations);
    }

    public static TextAnimation rainbow(String text, int ticksPerStep) {
        Component source = ColorUtils.translate(text);
        String plain = ColorUtils.stripColor(source);
        Style base = leadingDecorations(source, Style.empty());
        int length = Math.max(1, plain.length());
        List<Component> out = new ArrayList<>(length);
        List<Integer> durations = new ArrayList<>(length);
        TextColor[] colors = new TextColor[plain.length()];
        for (int shift = 0; shift < length; shift++) {
            for (int i = 0; i < colors.length; i++) {
                colors[i] = hue(((i + shift) % length) / (float) length);
            }
            out.add(paint(plain, base, colors));
            durations.add(ticksPerStep);
        }
        return new TextAnimation(out, durations);
    }

    private static TextColor hue(float hue) {
        return TextColor.color(Color.HSBtoRGB(hue, 0.85F, 1F) & 0xFFFFFF);
    }

    private static Component paint(String plain, Style base, TextColor[] colors) {
        boolean visibleSpaces = base.hasDecoration(TextDecoration.UNDERLINED) || base.hasDecoration(TextDecoration.STRIKETHROUGH);
        TextComponent.Builder line = Component.text().style(base);
        StringBuilder run = new StringBuilder();
        TextColor runColor = null;
        for (int i = 0; i < colors.length; i++) {
            char c = plain.charAt(i);
            boolean keep = c == ' ' && !visibleSpaces || Character.isLowSurrogate(c);
            TextColor color = keep && runColor != null ? runColor : colors[i];
            if (run.length() > 0 && !color.equals(runColor)) {
                line.append(Component.text(run.toString(), runColor));
                run.setLength(0);
            }
            runColor = color;
            run.append(c);
        }
        if (run.length() > 0) {
            line.append(Component.text(run.toString(), runColor));
        }
        return line.build();
    }

    private static Style leadingDecorations(Component component, Style inherited) {
        Style style = inherited.merge(component.style());
        if (component instanceof TextComponent text && !text.content().isEmpty()) {
            Style.Builder set = Style.style();
            style.decorations().forEach((decoration, state) -> {
                if (state != TextDecoration.State.NOT_SET) {
                    set.decoration(decoration, state);
                }
            });
            return set.build();
        }
        for (Component child : component.children()) {
            Style found = leadingDecorations(child, style);
            if (!found.isEmpty()) {
                return found;
            }
        }
        return Style.empty();
    }

    public Component frame(long tick) {
        int position = (int) Math.floorMod(tick, (long) cycle);
        int low = 0;
        int high = ends.length - 1;
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (ends[mid] > position) {
                high = mid;
            } else {
                low = mid + 1;
            }
        }
        return frames[low];
    }

    public int frameCount() {
        return frames.length;
    }

    public int cycleTicks() {
        return cycle;
    }

    private static TextColor lerp(TextColor from, TextColor to, double t) {
        int r = (int) Math.round(from.red() + (to.red() - from.red()) * t);
        int g = (int) Math.round(from.green() + (to.green() - from.green()) * t);
        int b = (int) Math.round(from.blue() + (to.blue() - from.blue()) * t);
        return TextColor.color(r, g, b);
    }

    static int visibleLength(String text) {
        int count = 0;
        for (int i = 0; i < text.length(); i = next(text, i)) {
            if (!isCode(text, i)) {
                count++;
            }
        }
        return count;
    }

    static String prefix(String text, int visible) {
        int seen = 0;
        int i = 0;
        while (i < text.length()) {
            if (!isCode(text, i)) {
                if (seen == visible) {
                    break;
                }
                seen++;
            }
            i = next(text, i);
        }
        return text.substring(0, i);
    }

    private static boolean isCode(String text, int i) {
        if (legacy(text, i)) {
            return true;
        }
        char c = text.charAt(i);
        return c == '<' && text.indexOf('>', i) > i + 1;
    }

    private static boolean legacy(String text, int i) {
        char c = text.charAt(i);
        return (c == '&' || c == '\u00a7') && i + 1 < text.length()
                && "0123456789abcdefklmnorABCDEFKLMNORxX#".indexOf(text.charAt(i + 1)) >= 0;
    }

    private static int next(String text, int i) {
        char c = text.charAt(i);
        if (legacy(text, i)) {
            if (text.charAt(i + 1) == '#' && i + 8 <= text.length()) {
                return i + 8;
            }
            return i + 2;
        }
        if (c == '<') {
            int close = text.indexOf('>', i);
            if (close > i + 1) {
                return close + 1;
            }
        }
        return i + Character.charCount(text.codePointAt(i));
    }
}
