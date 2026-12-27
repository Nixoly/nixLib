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
            "#", "&#", "&x", "ab12cd", "$1"};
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
            if (input.indexOf('\u00a7') < 0) {
                assertThat(ColorUtils.stripColor(input)).as(input).isEqualTo(plain.serialize(ColorUtils.translate(input)));
            }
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
        String text = input.replaceAll("(?i)&x&([0-9a-f])&([0-9a-f])&([0-9a-f])&([0-9a-f])&([0-9a-f])&([0-9a-f])", "<#$1$2$3$4$5$6>")
                .replaceAll("&#([A-Fa-f0-9]{6})", "<#$1>");
        for (int i = 0; i < NAMES.length; i++) {
            String code = Integer.toHexString(i);
            text = text.replace("&" + code, "<" + NAMES[i] + ">").replace("&" + code.toUpperCase(Locale.ROOT), "<" + NAMES[i] + ">");
        }
        return text.replaceAll("&[kK]", "<obfuscated>").replaceAll("&[lL]", "<bold>").replaceAll("&[mM]", "<strikethrough>")
                .replaceAll("&[nN]", "<underlined>").replaceAll("&[oO]", "<italic>").replaceAll("&[rR]", "<reset>");
    }
}
