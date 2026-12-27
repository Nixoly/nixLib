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
            "&x&1&2", "&", "&&", "&z", "x", " ", "Kills: 12", "ğüş", "\n", ">", "#", "&#", "&x"};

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
        assertThat(LegacyText.handles("\u00a7aHi")).isFalse();
    }

    private static Component viaMiniMessage(String input) {
        return MiniMessage.miniMessage().deserialize(ColorUtils.convertLegacy(input));
    }
}
