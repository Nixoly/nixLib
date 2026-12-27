package dev.nixoly.nixlib.messages;

import dev.nixoly.nixlib.utils.ColorUtils;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ComponentLike;
import net.kyori.adventure.text.TextComponent;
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

    private final Component tree;
    private final List<String> names;

    private ParsedLine(Component tree, List<String> names) {
        this.tree = tree;
        this.names = names;
    }

    static ParsedLine of(String miniTemplate) {
        if (miniTemplate.indexOf(MARK) >= 0) {
            return null;
        }
        List<String> names = new ArrayList<>(4);
        try {
            Component tree = ColorUtils.miniMessage(miniTemplate, inserting(name -> {
                int index = names.indexOf(name);
                if (index < 0) {
                    index = names.size();
                    names.add(name);
                }
                return new String(new char[]{MARK, (char) (FIRST_INDEX + index)});
            }));
            String[] samples = new String[names.size()];
            Arrays.setAll(samples, i -> SAMPLE + i);
            Component parsed = ColorUtils.miniMessage(miniTemplate, inserting(name -> samples[names.indexOf(name)]));
            return fill(tree, samples).equals(parsed) ? new ParsedLine(tree, List.copyOf(names)) : null;
        } catch (ParsingException e) {
            return null;
        }
    }

    private static TagResolver inserting(UnaryOperator<String> textFor) {
        return TagResolver.resolver("arg", (queue, context) ->
                Tag.selfClosingInserting(Component.text(textFor.apply(queue.popOr("arg needs a name").value()))));
    }

    Component fill(Map<String, Object> values) {
        Object[] parts = new Object[names.size()];
        boolean plain = true;
        for (int i = 0; i < parts.length; i++) {
            Object value = values.get(names.get(i));
            if (value instanceof ComponentLike component) {
                parts[i] = component.asComponent();
                plain = false;
                continue;
            }
            String text = value == null ? "{" + names.get(i) + "}" : String.valueOf(value);
            parts[i] = text;
            plain &= !text.isBlank();
        }
        Component filled = fill(tree, parts);
        return plain ? filled : filled.compact();
    }

    private static Component fill(Component node, Object[] parts) {
        Component out = node;
        List<Component> replaced = null;
        if (node instanceof TextComponent text && text.content().indexOf(MARK) >= 0) {
            List<Component> inserted = new ArrayList<>(0);
            out = text.content(fill(text.content(), parts, inserted));
            if (!inserted.isEmpty()) {
                replaced = inserted;
            }
        }
        List<Component> children = node.children();
        int offset = replaced == null ? 0 : replaced.size();
        if (offset > 0) {
            replaced.addAll(children);
        }
        for (int i = 0; i < children.size(); i++) {
            Component child = children.get(i);
            Component filled = fill(child, parts);
            if (filled != child) {
                if (replaced == null) {
                    replaced = new ArrayList<>(children);
                }
                replaced.set(offset + i, filled);
            }
        }
        return replaced == null ? out : out.children(replaced);
    }

    private static String fill(String content, Object[] parts, List<Component> inserted) {
        StringBuilder out = new StringBuilder(content.length() + 32);
        String first = null;
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (c != MARK || i + 1 == content.length()) {
                out.append(c);
                continue;
            }
            Object part = parts[content.charAt(++i) - FIRST_INDEX];
            if (part instanceof Component component) {
                if (first == null) {
                    first = out.toString();
                } else {
                    inserted.add(Component.text(out.toString()));
                }
                inserted.add(component);
                out.setLength(0);
            } else {
                out.append(part);
            }
        }
        if (first == null) {
            return out.toString();
        }
        inserted.add(Component.text(out.toString()));
        return first;
    }
}
