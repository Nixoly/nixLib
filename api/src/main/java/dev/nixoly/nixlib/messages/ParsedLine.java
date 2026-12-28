package dev.nixoly.nixlib.messages;

import dev.nixoly.nixlib.utils.ColorUtils;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ComponentLike;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.minimessage.ParsingException;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

final class ParsedLine {

    private static final char MARK = '\uFDD0';
    private static final char FIRST_INDEX = '\uE000';
    private static final String SAMPLE = "a value about as long as a sentence ";

    private final String template;
    private final Component tree;
    private final List<String> names;
    private final boolean events;

    private ParsedLine(String template, Component tree, List<String> names, boolean events) {
        this.template = template;
        this.tree = tree;
        this.names = names;
        this.events = events;
    }

    /** Stands for a value where a tag cannot go, such as a click command. {@code names} keeps the placeholder behind each index. */
    static String mark(String name, List<String> names) {
        return new String(new char[]{MARK, (char) (FIRST_INDEX + index(name, names))});
    }

    static String withoutMarks(String text) {
        return text.indexOf(MARK) < 0 ? text : text.replace(String.valueOf(MARK), "");
    }

    static ParsedLine uncached(String miniTemplate, List<String> marked) {
        return new ParsedLine(miniTemplate, null, marked, !marked.isEmpty());
    }

    static ParsedLine of(String miniTemplate, List<String> marked) {
        List<String> names = new ArrayList<>(marked);
        boolean events = !marked.isEmpty();
        Component tree;
        try {
            tree = ColorUtils.miniMessage(miniTemplate, inserting(name -> mark(name, names)));
            String[] samples = new String[names.size()];
            Arrays.setAll(samples, i -> SAMPLE + i);
            Component parsed = ColorUtils.miniMessage(miniTemplate, inserting(name -> samples[names.indexOf(name)]));
            if (!fill(tree, samples, events).equals(events ? fill(parsed, samples, true) : parsed)) {
                tree = null;
            }
        } catch (ParsingException e) {
            tree = null;
        }
        return new ParsedLine(miniTemplate, tree, List.copyOf(names), events);
    }

    boolean cached() {
        return tree != null;
    }

    private static int index(String name, List<String> names) {
        int index = names.indexOf(name);
        if (index < 0) {
            index = names.size();
            names.add(name);
        }
        return index;
    }

    private static TagResolver inserting(UnaryOperator<String> textFor) {
        return TagResolver.resolver("arg", (queue, context) ->
                Tag.selfClosingInserting(Component.text(textFor.apply(queue.popOr("arg needs a name").value()))));
    }

    Component fill(Map<String, Object> values) {
        Object[] parts = new Object[names.size()];
        boolean plain = true;
        for (int i = 0; i < parts.length; i++) {
            Object value = value(names.get(i), values);
            if (value instanceof ComponentLike component) {
                parts[i] = component.asComponent();
                plain = false;
                continue;
            }
            String text = String.valueOf(value);
            parts[i] = text;
            plain &= !text.isBlank();
        }
        if (tree == null) {
            Component parsed = ColorUtils.miniMessage(template, arguments(values));
            return events ? fill(parsed, parts, true) : parsed;
        }
        Component filled = fill(tree, parts, events);
        return plain ? filled : filled.compact();
    }

    /** Names written as {@code %name%} keep their percent signs, so a missing value shows the text the owner wrote. */
    private static Object value(String name, Map<String, Object> values) {
        boolean percent = name.length() > 2 && name.charAt(0) == '%';
        Object value = values.get(percent ? name.substring(1, name.length() - 1) : name);
        if (value != null) {
            return value;
        }
        return percent ? name : "{" + name + "}";
    }

    static TagResolver arguments(Map<String, Object> values) {
        return TagResolver.resolver("arg", (queue, context) -> {
            Object value = value(queue.popOr("arg needs a name").value(), values);
            return Tag.selfClosingInserting(value instanceof ComponentLike component
                    ? component
                    : Component.text(String.valueOf(value)));
        });
    }

    private static Component fill(Component node, Object[] parts, boolean events) {
        Component out = node;
        List<Component> replaced = null;
        if (node instanceof TextComponent text && text.content().indexOf(MARK) >= 0) {
            List<Component> inserted = new ArrayList<>(0);
            out = text.content(fill(text.content(), parts, inserted));
            if (!inserted.isEmpty()) {
                replaced = inserted;
            }
        }
        if (events) {
            Style style = fill(out.style(), parts);
            if (style != out.style()) {
                out = out.style(style);
            }
        }
        List<Component> children = node.children();
        int offset = replaced == null ? 0 : replaced.size();
        if (offset > 0) {
            replaced.addAll(children);
        }
        for (int i = 0; i < children.size(); i++) {
            Component child = children.get(i);
            Component filled = fill(child, parts, events);
            if (filled != child) {
                if (replaced == null) {
                    replaced = new ArrayList<>(children);
                }
                replaced.set(offset + i, filled);
            }
        }
        return replaced == null ? out : out.children(replaced);
    }

    private static Style fill(Style style, Object[] parts) {
        Style out = style;
        ClickEvent click = style.clickEvent();
        if (click != null && click.value().indexOf(MARK) >= 0) {
            out = out.clickEvent(ClickEvent.clickEvent(click.action(), fill(click.value(), parts, null)));
        }
        HoverEvent<?> hover = style.hoverEvent();
        if (hover != null && hover.value() instanceof Component text) {
            out = out.hoverEvent(HoverEvent.showText(fill(text, parts, true)));
        }
        String insertion = style.insertion();
        if (insertion != null && insertion.indexOf(MARK) >= 0) {
            out = out.insertion(fill(insertion, parts, null));
        }
        return out;
    }

    private static String fill(String content, Object[] parts, List<Component> inserted) {
        StringBuilder out = new StringBuilder(content.length() + 32);
        String first = null;
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            int index = c == MARK && i + 1 < content.length() ? content.charAt(i + 1) - FIRST_INDEX : -1;
            if (index < 0 || index >= parts.length) {
                out.append(c);
                continue;
            }
            i++;
            Object part = parts[index];
            if (!(part instanceof Component component)) {
                out.append(part);
            } else if (inserted == null) {
                out.append(ColorUtils.stripColor(component));
            } else {
                if (first == null) {
                    first = out.toString();
                } else {
                    inserted.add(Component.text(out.toString()));
                }
                inserted.add(component);
                out.setLength(0);
            }
        }
        if (first == null) {
            return out.toString();
        }
        inserted.add(Component.text(out.toString()));
        return first;
    }
}
