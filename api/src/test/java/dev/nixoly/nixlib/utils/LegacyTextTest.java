package dev.nixoly.nixlib.utils;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.SplittableRandom;

import static org.assertj.core.api.Assertions.assertThat;

class LegacyTextTest {

    private static final String[] PIECES = {"&a", "&C", "&l", "&n", "&r", "&#FF8800", "&#ff88", "&x&1&2&3&4&5&6", "&X&f&F&8&8&0&0",
            "&x&1&2", "&", "&&", "&z", "x", " ", "Kills: 12", "ğüş", "\n", ">", "#", "&#", "&x",
            "\u00a7a", "\u00a7L", "\u00a7r", "\u00a7#FF8800", "\u00a7x\u00a71\u00a72\u00a73\u00a74\u00a75\u00a76", "\u00a7", "\u00a7z"};

    @ParameterizedTest
    @ValueSource(strings = {"plain", "&", "&a", "&aHi", "a&", "&l&cBold red", "&aone&rtwo&bthree", "&r&r", "&7Kills: &f12 &8| &#ff8800Coins",
            "&x&F&F&8&8&0&0orange", "Tom & Jerry", "&&aHi", "&k&l&m&n&o!"})
    void readsTheSameAsMiniMessage(String input) {
        assertThat(LegacyText.parse(input)).isEqualTo(viaMiniMessage(input));
    }

    @Test
    void randomMixesReadTheSameAsMiniMessage() {
        SplittableRandom random = new SplittableRandom(7);
        for (int i = 0; i < 20_000; i++) {
            StringBuilder text = new StringBuilder();
            for (int n = random.nextInt(9); n >= 0; n--) {
                text.append(PIECES[random.nextInt(PIECES.length)]);
            }
            String input = text.toString();
            assertThat(LegacyText.parse(input)).as(input).isEqualTo(viaMiniMessage(input));
        }
    }

    @Test
    void leavesTagsAndEscapesToMiniMessage() {
        assertThat(LegacyText.handles("&aHi")).isTrue();
        assertThat(LegacyText.handles("&aHi <b>")).isFalse();
        assertThat(LegacyText.handles("a\\b")).isFalse();
        assertThat(LegacyText.handles("\u00a7aHi")).isTrue();
    }

    @Test
    void longColouredTextKeepsItsStyles() {
        String text = "&ax&bx".repeat(5_000);

        assertThat(ColorUtils.stripColor(text)).isEqualTo("x".repeat(10_000));
        assertThat(ColorUtils.toLegacySection(ColorUtils.translate(text))).isEqualTo(text.replace('&', '\u00a7'));
        assertThat(ColorUtils.toLegacySection(ColorUtils.translate("&l" + text + "&ry")))
                .isEqualTo("\u00a7a\u00a7lx\u00a7b\u00a7lx".repeat(5_000) + "\u00a7ry");
    }

    private static Component viaMiniMessage(String input) {
        return MiniMessage.miniMessage().deserialize(ColorUtils.convertLegacy(input));
    }
}
