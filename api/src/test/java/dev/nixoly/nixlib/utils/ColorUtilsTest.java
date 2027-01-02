package dev.nixoly.nixlib.utils;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class ColorUtilsTest {

    @Test
    void parsesAmpersandToComponent() {
        Component c = ColorUtils.parse("&aHello");
        assertThat(c).isNotNull();
        String legacy = ColorUtils.toLegacySection(c);
        assertThat(legacy).contains("\u00a7a");
        assertThat(ColorUtils.stripColor(c)).isEqualTo("Hello");
    }

    @Test
    void parsesBukkitStyleHex() {
        Component c = ColorUtils.parse("&#FF8800orange");
        assertThat(ColorUtils.stripColor(c)).isEqualTo("orange");

        TextColor expected = TextColor.fromHexString("#FF8800");
        assertThat(c.color() != null ? c.color() : findFirstColor(c)).isEqualTo(expected);
    }

    @Test
    void stripsBothAmpersandAndHex() {
        String stripped = ColorUtils.stripColor("&aHello &#FF8800World");
        assertThat(stripped).isEqualTo("Hello World");
    }

    @Test
    void miniMessageParsesTags() {
        Component c = ColorUtils.miniMessage("<red>danger</red>");
        TextColor colour = c.color() != null ? c.color() : findFirstColor(c);
        assertThat(colour).isEqualTo(NamedTextColor.RED);
        assertThat(ColorUtils.stripColor(c)).isEqualTo("danger");
    }

    @Test
    void nullAndEmptyAreSafe() {
        assertThat(ColorUtils.parse(null)).isEqualTo(Component.empty());
        assertThat(ColorUtils.parse("")).isEqualTo(Component.empty());
        assertThat(ColorUtils.stripColor((String) null)).isNull();
        assertThat(ColorUtils.toLegacySection(null)).isEmpty();
    }

    @Test
    void plainTextRoundTripsThroughLegacySerializer() {
        Component c = ColorUtils.parse("plain text");
        assertThat(ColorUtils.toLegacySection(c)).isEqualTo("plain text");
    }

    @Test
    void parseAllOnListProducesMatchingSize() {
        var parsed = ColorUtils.parseAll(java.util.List.of("&aa", "&bb", "&cc"));
        assertThat(parsed).hasSize(3);
        assertThat(ColorUtils.stripColor(parsed.get(0))).isEqualTo("a");
    }

    @Test
    void translateMixesAmpCodesAndMiniMessageTags() {
        Component c = ColorUtils.translate("&aGreen <bold>and bold</bold>");
        assertThat(ColorUtils.stripColor(c)).isEqualTo("Green and bold");
        String mm = ColorUtils.toMiniMessage(c);
        assertThat(mm).contains("green");
        assertThat(mm).contains("bold");
    }

    @Test
    void translateConvertsBukkitHexToMiniMessageHex() {
        Component c = ColorUtils.translate("&#FF8800orange");
        TextColor colour = c.color() != null ? c.color() : findFirstColor(c);
        assertThat(colour).isEqualTo(TextColor.fromHexString("#FF8800"));
        assertThat(ColorUtils.stripColor(c)).isEqualTo("orange");
    }

    @Test
    void translatePassesThroughPureMiniMessage() {
        Component c = ColorUtils.translate("<red>danger</red> ahead");
        TextColor colour = c.color() != null ? c.color() : findFirstColor(c);
        assertThat(colour).isEqualTo(NamedTextColor.RED);
        assertThat(ColorUtils.stripColor(c)).isEqualTo("danger ahead");
    }

    @Test
    void translateConvertsUnusualLegacyHexToColour() {
        Component c = ColorUtils.translate("&x&F&F&8&8&0&0orange");
        TextColor colour = c.color() != null ? c.color() : findFirstColor(c);
        assertThat(colour).isEqualTo(TextColor.fromHexString("#FF8800"));
        assertThat(ColorUtils.stripColor(c)).isEqualTo("orange");
    }

    @Test
    void translateUnusualLegacyHexIsCaseInsensitive() {
        Component c = ColorUtils.translate("&X&f&F&8&8&0&0mix");
        TextColor colour = c.color() != null ? c.color() : findFirstColor(c);
        assertThat(colour).isEqualTo(TextColor.fromHexString("#FF8800"));
        assertThat(ColorUtils.stripColor(c)).isEqualTo("mix");
    }

    @Test
    void translateHandlesAllThreeFormatsTogether() {
        Component c = ColorUtils.translate("<red>a</red> &bb &#00FF00c &x&1&2&3&4&5&6d");
        assertThat(ColorUtils.stripColor(c)).isEqualTo("a b c d");
    }

    @Test
    void translateNullAndEmptyReturnEmpty() {
        assertThat(ColorUtils.translate(null)).isEqualTo(Component.empty());
        assertThat(ColorUtils.translate("")).isEqualTo(Component.empty());
    }

    @Test
    void translateAllMatchesInputSize() {
        var lines = java.util.List.of("&aone", "<red>two</red>", "plain three");
        var components = ColorUtils.translateAll(lines);
        assertThat(components).hasSize(3);
        assertThat(ColorUtils.stripColor(components.get(0))).isEqualTo("one");
        assertThat(ColorUtils.stripColor(components.get(1))).isEqualTo("two");
        assertThat(ColorUtils.stripColor(components.get(2))).isEqualTo("plain three");
    }

    @Test
    void repeatedTranslationUsesCachedComponent() {
        Component first = ColorUtils.translate("<gradient:red:gold>cached menu text</gradient>");
        Component second = ColorUtils.translate("<gradient:red:gold>cached menu text</gradient>");

        assertThat(second).isSameAs(first);
    }

    @ParameterizedTest
    @ValueSource(strings = {"&aHello", "&l&cBold &rplain", "&#FF8800orange", "&x&F&F&8&8&0&0orange", "&CUpper &Kcase",
            "<red>danger</red> &aahead", "&aGreen <bold>bold</bold> &#00ff00hex", "<hover:show_text:'&aHi &#ff0000there'>&ehover</hover>",
            "<click:run_command:'/menu &aopen'>&eclick</click>", "<gradient:red:gold>&lwave</gradient>", "a \\<b> &cescaped"})
    void sectionCodesReadLikeAmpersandCodes(String input) {
        String section = input.replace('&', '\u00a7');

        assertThat(ColorUtils.translate(section)).isEqualTo(ColorUtils.translate(input));
        assertThat(ColorUtils.translate(section + " <name>", Placeholder.unparsed("name", "\u00a7cSteve")))
                .isEqualTo(ColorUtils.translate(input + " <name>", Placeholder.unparsed("name", "\u00a7cSteve")));
        assertThat(ColorUtils.convertLegacy(section)).isEqualTo(ColorUtils.convertLegacy(input));
        assertThat(ColorUtils.stripColor(section)).isEqualTo(ColorUtils.stripColor(input));
    }

    @Test
    void menuTitleWithSectionCodesIsColoured() {
        Component title = Component.text("Öldürme Efektleri", NamedTextColor.BLACK);

        assertThat(ColorUtils.translate("\u00a70Öldürme Efektleri")).isEqualTo(title);
        assertThat(ColorUtils.translate("\u00a70<menu>", Placeholder.parsed("menu", "Öldürme Efektleri"))).isEqualTo(title);
        assertThat(ColorUtils.convertLegacy("\u00a70Öldürme Efektleri")).isEqualTo("<black>Öldürme Efektleri");
        assertThat(ColorUtils.stripColor("\u00a70Öldürme Efektleri")).isEqualTo("Öldürme Efektleri");
        assertThat(ColorUtils.translateAll(List.of("\u00a70Öldürme Efektleri"))).containsExactly(title);
    }

    @Test
    void sectionCodesMixWithAmpersandCodesHexAndTags() {
        String line = "\u00a76\u00a7lMağaza &8» \u00a7x\u00a7f\u00a7f\u00a78\u00a78\u00a70\u00a70Kılıç \u00a7#00ff00Ok <red>yeni</red> \u00a7r&7%50";
        String expected = "\u00a76\u00a7lMağaza \u00a78\u00a7l» \u00a7x\u00a7f\u00a7f\u00a78\u00a78\u00a70\u00a70\u00a7lKılıç "
                + "\u00a7x\u00a70\u00a70\u00a7f\u00a7f\u00a70\u00a70\u00a7lOk \u00a7c\u00a7lyeni";

        assertThat(ColorUtils.convertLegacy(line))
                .isEqualTo("<gold><bold>Mağaza <dark_gray>» <#ff8800>Kılıç <#00ff00>Ok <red>yeni</red> <reset><gray>%50");
        assertThat(ColorUtils.toLegacySection(ColorUtils.translate(line))).startsWith(expected).endsWith("\u00a77%50");
        assertThat(ColorUtils.toLegacySection(ColorUtils.translate(line.replace("Ok", "<item>"), Placeholder.unparsed("item", "Ok"))))
                .startsWith(expected).endsWith("\u00a77%50");
        assertThat(ColorUtils.stripColor(line)).isEqualTo("Mağaza » Kılıç Ok yeni %50");
    }

    @Test
    void sectionCodesInParsedPlaceholdersAreColoured() {
        assertThat(ColorUtils.translate("&7Hi <name>!", Placeholder.parsed("name", "\u00a7cSteve \u00a7#ff8800<b>R&D</b>")))
                .isEqualTo(ColorUtils.miniMessage("<gray>Hi <red>Steve <#ff8800><b>R&D</b>!"));
        assertThat(ColorUtils.translate("<hover:show_text:'<name>'>x</hover>", Placeholder.parsed("name", "\u00a7cSteve")))
                .isEqualTo(ColorUtils.miniMessage("<hover:show_text:'<red>Steve'>x</hover>"));
        assertThat(ColorUtils.translate("<name>", Placeholder.parsed("name", "&cSteve"))).isEqualTo(Component.text("&cSteve"));
        assertThat(ColorUtils.translate("<name>ced", Placeholder.parsed("name", "Steve\u00a7"))).isEqualTo(Component.text("Steveced"));
        assertThat(ColorUtils.translate("\u00a7<name>", Placeholder.parsed("name", "bob"))).isEqualTo(Component.text("bob"));
        assertThat(ColorUtils.translate("<name>", Placeholder.unparsed("name", "\u00a7cSteve"))).isEqualTo(Component.text("\u00a7cSteve"));
    }

    @Test
    void sectionSignBeforeAnyCharacterIsSafe() {
        for (int c = 0; c <= Character.MAX_VALUE; c++) {
            String text = "\u00a7" + (char) c;
            assertThatCode(() -> ColorUtils.translate(text + "<b>x")).as("%04x", c).doesNotThrowAnyException();
        }
        assertThat(ColorUtils.stripColor("50\u00a7 <b>off \u00a7")).isEqualTo("50\u00a7 off \u00a7");
        assertThat(ColorUtils.stripColor("50\u00a7 off \u00a7z")).isEqualTo("50\u00a7 off \u00a7z");
    }

    private static TextColor findFirstColor(Component component) {
        if (component.color() != null) return component.color();
        for (Component child : component.children()) {
            TextColor found = findFirstColor(child);
            if (found != null) return found;
        }
        return null;
    }
}
