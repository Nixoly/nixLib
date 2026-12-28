package dev.nixoly.nixlib.messages;

import dev.nixoly.nixlib.utils.ColorUtils;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

import static org.assertj.core.api.Assertions.assertThat;

class ParsedLineTest {

    private static final String[] PIECES = {"<arg:'a'>", "<arg:'b'>", "<arg:'missing'>", "<red>", "</red>", "<bold>", "<gray>", " ",
            "hello ", "<reset>", "<hover:show_text:'<arg:'a'>'>", "</hover>", "<click:run_command:'/x'>", "</click>",
            "<gradient:red:gold>", "</gradient>", "<newline>", "<#ff8800>", "<lang:key:'<arg:'b'>'>", "!", "<u>", "</u>"};
    private static final Object[] VALUES = {"Steve", 42, "  padded ", "<red>raw", "line\nbreak", "", " ", 1.5D,
            Component.text("styled", NamedTextColor.AQUA), Component.text("plain"), Component.empty(),
            Component.text("a", NamedTextColor.RED).append(Component.text("b", NamedTextColor.GRAY))};

    @Test
    void fillsValuesWithoutParsingAgain() {
        ParsedLine line = ParsedLine.of("<gray>You paid <yellow><arg:'amount'></yellow> to <arg:'player'>.", List.of());

        assertThat(line.cached()).isTrue();
        assertThat(line.fill(Map.of("amount", 5, "player", "<red>Alex")))
                .isEqualTo(parse("<gray>You paid <yellow><arg:'amount'></yellow> to <arg:'player'>.", Map.of("amount", 5, "player", "<red>Alex")));
    }

    @Test
    void valuesInsideGradientsAndHoversAreLeftToTheParser() {
        assertThat(ParsedLine.of("<gradient:red:gold>Hi <arg:'a'></gradient>", List.of()).cached()).isFalse();
        assertThat(ParsedLine.of("<gradient:red:gold>Hi <gray><arg:'a'></gray> there</gradient>", List.of()).cached()).isFalse();
        assertThat(ParsedLine.of("<hover:show_text:'<arg:a>'>Hi</hover>", List.of()).cached()).isFalse();
    }

    @Test
    void looksTheSameAsParsingTheWholeLine() {
        SplittableRandom random = new SplittableRandom(3);
        int filled = 0;
        for (int round = 0; round < 40_000; round++) {
            StringBuilder template = new StringBuilder();
            for (int i = random.nextInt(9); i >= 0; i--) {
                template.append(PIECES[random.nextInt(PIECES.length)]);
            }
            ParsedLine line = ParsedLine.of(template.toString(), List.of());
            if (!line.cached()) {
                continue;
            }
            Map<String, Object> values = new HashMap<>();
            values.put("a", VALUES[random.nextInt(VALUES.length)]);
            values.put("b", VALUES[random.nextInt(VALUES.length)]);
            filled++;
            Component result = line.fill(values);
            Component expected = parse(template.toString(), values);
            if (isPlain(values.get("a")) && isPlain(values.get("b"))) {
                assertThat(result).as("%s with %s", template, values).isEqualTo(expected);
            }
            assertThat(appearance(result)).as("%s with %s", template, values).isEqualTo(appearance(expected));
        }
        assertThat(filled).isGreaterThan(5_000);
    }

    private static boolean isPlain(Object value) {
        return !(value instanceof Component) && !String.valueOf(value).isBlank();
    }

    private static List<String> appearance(Component component) {
        List<String> out = new ArrayList<>();
        appearance(component, Style.empty(), out);
        return out;
    }

    private static void appearance(Component node, Style parent, List<String> out) {
        Style style = node.style().merge(parent, Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
        if (node instanceof TextComponent text) {
            boolean lined = style.hasDecoration(TextDecoration.UNDERLINED) || style.hasDecoration(TextDecoration.STRIKETHROUGH);
            text.content().codePoints().forEach(c -> out.add(Character.toString(c)
                    + (Character.isWhitespace(c) && !lined ? "" : String.valueOf(style.color()))
                    + style.hasDecoration(TextDecoration.BOLD) + lined + style.clickEvent() + style.hoverEvent()));
        } else {
            out.add(node.children(List.of()).style(style).toString());
        }
        for (Component child : node.children()) {
            appearance(child, style, out);
        }
    }

    private static Component parse(String template, Map<String, Object> values) {
        return ColorUtils.miniMessage(template, TagResolver.resolver("arg", (queue, context) -> {
            String name = queue.pop().value();
            Object value = values.get(name);
            return Tag.selfClosingInserting(value == null ? Component.text("{" + name + "}")
                    : value instanceof Component component ? component : Component.text(String.valueOf(value)));
        }));
    }
}
