package dev.nixoly.nixlib.utils;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.PreProcess;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import java.util.ArrayList;
import java.util.List;

public final class ColorUtils {

    private static final MiniMessage MINI = MiniMessage.miniMessage();

    private static final LegacyComponentSerializer AMP_LEGACY = LegacyComponentSerializer.builder()
            .character('&')
            .hexColors()
            .useUnusualXRepeatedCharacterHexFormat()
            .build();

    private static final LegacyComponentSerializer SECTION_LEGACY = LegacyComponentSerializer.builder()
            .character(LegacyComponentSerializer.SECTION_CHAR)
            .hexColors()
            .useUnusualXRepeatedCharacterHexFormat()
            .build();

    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    private static final ComponentCache TRANSLATED =
            new ComponentCache(2048, input -> LegacyText.handles(input)
                    ? LegacyText.parse(input)
                    : MINI.deserialize(LegacyText.toMiniMessage(input)));
    private static final ComponentCache LEGACY =
            new ComponentCache(1024, input -> AMP_LEGACY.deserialize(LegacyText.spreadHex(input)));
    private static final ComponentCache MINI_ONLY = new ComponentCache(1024, MINI::deserialize);

    private ColorUtils() {}

    public static Component parse(String input) {
        if (input == null || input.isEmpty()) return Component.empty();
        return LEGACY.get(input);
    }

    public static Component miniMessage(String input) {
        if (input == null || input.isEmpty()) return Component.empty();
        return MINI_ONLY.get(input);
    }

    public static Component miniMessage(String input, TagResolver... resolvers) {
        if (input == null || input.isEmpty()) return Component.empty();
        return MINI.deserialize(input, resolvers);
    }

    public static String convertLegacy(String input) {
        if (input == null || input.isEmpty()) return "";
        return LegacyText.toMiniMessage(input);
    }

    public static Component translate(String input) {
        if (input == null || input.isEmpty()) return Component.empty();
        return TRANSLATED.get(input);
    }

    public static Component translate(String input, TagResolver... resolvers) {
        if (input == null || input.isEmpty()) return Component.empty();
        return MINI.deserialize(LegacyText.template(input), new SectionValues(TagResolver.resolver(resolvers)));
    }

    public static List<Component> parseAll(List<String> lines) {
        if (lines == null) return List.of();
        List<Component> out = new ArrayList<>(lines.size());
        for (String line : lines) out.add(parse(line));
        return out;
    }

    public static List<Component> translateAll(List<String> lines) {
        if (lines == null) return List.of();
        List<Component> out = new ArrayList<>(lines.size());
        for (String line : lines) out.add(translate(line));
        return out;
    }

    public static String toLegacySection(Component component) {
        if (component == null) return "";
        return SECTION_LEGACY.serialize(component);
    }

    public static String toMiniMessage(Component component) {
        if (component == null) return "";
        return MINI.serialize(component);
    }

    public static String stripColor(String input) {
        if (input == null) return null;
        if (input.indexOf('&') < 0 && input.indexOf('\u00a7') < 0 && LegacyText.handles(input)) return input;
        return PLAIN.serialize(translate(input));
    }

    public static String stripColor(Component component) {
        if (component == null) return "";
        if (component instanceof TextComponent text && text.children().isEmpty()) return text.content();
        return PLAIN.serialize(component);
    }

    private record SectionValues(TagResolver resolver) implements TagResolver {

        @Override
        public Tag resolve(String name, ArgumentQueue arguments, Context context) {
            Tag tag = resolver.resolve(name, arguments, context);
            return tag instanceof PreProcess parsed && parsed.value().indexOf('\u00a7') >= 0
                    ? Tag.preProcessParsed(LegacyText.sectionsToMiniMessage(parsed.value()))
                    : tag;
        }

        @Override
        public boolean has(String name) {
            return resolver.has(name);
        }
    }
}
