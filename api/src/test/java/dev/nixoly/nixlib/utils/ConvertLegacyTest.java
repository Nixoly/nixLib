package dev.nixoly.nixlib.utils;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.SplittableRandom;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

class ConvertLegacyTest {

    private static final String[] PIECES = {"&a", "&C", "&l", "&r", "&R", "&#FF8800", "&#ff88", "&#zz8800", "&x&1&2&3&4&5&6",
            "&X&f&F&8&8&0&0", "&x&1&2", "&", "&&", "&z", "x", " ", "Kills: 12", "\u011f\u00fc\u015f", "<bold>", "<", ">", "\\", "\u00a7a",
            "#", "&#", "&x", "ab12cd", "$1", "\u00a7C", "\u00a7l", "\u00a7R", "\u00a7#FF8800", "\u00a7#ff88", "\u00a7", "\u00a7z", "\u00a7x",
            "\u00a7x\u00a71\u00a72\u00a73\u00a74\u00a75\u00a76", "\u00a7X\u00a7f&F\u00a78&8\u00a70&0"};
    private static final String[] NAMES = {"black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple", "gold",
            "gray", "dark_gray", "blue", "green", "aqua", "red", "light_purple", "yellow", "white"};

    @Test
    void convertsLikeOneReplacementPerCode() {
        forRandomLines(input -> assertThat(ColorUtils.convertLegacy(input)).as(input).isEqualTo(stepByStep(input)));
    }

    @Test
    void parseReadsShortHexLikeTheLongForm() {
        LegacyComponentSerializer legacy = LegacyComponentSerializer.builder().character('&').hexColors()
                .useUnusualXRepeatedCharacterHexFormat().build();
        forRandomLines(input -> {
            String longForm = input.replaceAll("&#([A-Fa-f0-9])([A-Fa-f0-9])([A-Fa-f0-9])([A-Fa-f0-9])([A-Fa-f0-9])([A-Fa-f0-9])",
                    "&x&$1&$2&$3&$4&$5&$6");
            Component expected = input.isEmpty() ? Component.empty() : legacy.deserialize(longForm);
            assertThat(ColorUtils.parse(input)).as(input).isEqualTo(expected);
        });
    }

    @Test
    void stripColorLeavesOnlyTheText() {
        PlainTextComponentSerializer plain = PlainTextComponentSerializer.plainText();
        forRandomLines(input -> {
            assertThat(ColorUtils.stripColor(input)).as(input).isEqualTo(plain.serialize(ColorUtils.translate(input)));
            assertThat(ColorUtils.stripColor(ColorUtils.parse(input))).as(input).isEqualTo(plain.serialize(ColorUtils.parse(input)));
        });
    }

    private static void forRandomLines(Consumer<String> check) {
        SplittableRandom random = new SplittableRandom(11);
        for (int i = 0; i < 20_000; i++) {
            StringBuilder text = new StringBuilder();
            for (int n = random.nextInt(8); n > 0; n--) {
                text.append(PIECES[random.nextInt(PIECES.length)]);
            }
            check.accept(text.toString());
        }
    }

    private static String stepByStep(String input) {
        String text = input.replaceAll("(?i)S x S([0-9a-f]) S([0-9a-f]) S([0-9a-f]) S([0-9a-f]) S([0-9a-f]) S([0-9a-f])".replace(" ", "")
                        .replace("S", "[&\u00a7]"), "<#$1$2$3$4$5$6>")
                .replaceAll("[&\u00a7]#([A-Fa-f0-9]{6})", "<#$1>");
        for (int i = 0; i < NAMES.length; i++) {
            String code = Integer.toHexString(i);
            text = text.replaceAll("[&\u00a7][" + code + code.toUpperCase(Locale.ROOT) + "]", "<" + NAMES[i] + ">");
        }
        return text.replaceAll("[&\u00a7][kK]", "<obfuscated>").replaceAll("[&\u00a7][lL]", "<bold>")
                .replaceAll("[&\u00a7][mM]", "<strikethrough>").replaceAll("[&\u00a7][nN]", "<underlined>")
                .replaceAll("[&\u00a7][oO]", "<italic>").replaceAll("[&\u00a7][rR]", "<reset>");
    }
}
