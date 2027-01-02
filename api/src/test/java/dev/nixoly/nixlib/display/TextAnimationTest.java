package dev.nixoly.nixlib.display;

import dev.nixoly.nixlib.utils.ColorUtils;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TextAnimationTest {

    @Test
    void framesLastTheirTicksAndLoop() {
        TextAnimation dots = TextAnimation.frames(5, "&7.", "&7..", "&7...");

        assertThat(dots.cycleTicks()).isEqualTo(15);
        assertThat(plain(dots, 0)).isEqualTo(".");
        assertThat(plain(dots, 4)).isEqualTo(".");
        assertThat(plain(dots, 5)).isEqualTo("..");
        assertThat(plain(dots, 14)).isEqualTo("...");
        assertThat(plain(dots, 15)).isEqualTo(".");
        assertThat(dots.frame(7)).isSameAs(dots.frame(8));
    }

    @Test
    void typewriterSkipsColourCodes() {
        TextAnimation typing = TextAnimation.typewriter("&aHi &#ff0000R&Z", 2, 10);

        assertThat(typing.frameCount()).isEqualTo(6);
        assertThat(plain(typing, 0)).isEqualTo("H");
        assertThat(plain(typing, 6)).isEqualTo("Hi R");
        assertThat(plain(typing, 10)).isEqualTo("Hi R&Z");
        assertThat(typing.cycleTicks()).isEqualTo(20);
    }

    @Test
    void blinkAndGradientCycle() {
        TextAnimation blink = TextAnimation.blink("&cALERT", 10, 5);
        TextAnimation wave = TextAnimation.gradientScroll("abcd", NamedTextColor.RED, NamedTextColor.BLUE, 1);

        assertThat(plain(blink, 9)).isEqualTo("ALERT");
        assertThat(plain(blink, 12)).isEmpty();
        assertThat(wave.frameCount()).isEqualTo(4);
        assertThat(plain(wave, 3)).isEqualTo("abcd");
        assertThat(wave.frame(0)).isNotEqualTo(wave.frame(1));
    }

    @Test
    void gradientKeepsBoldAndMergesSameColour() {
        Component bold = TextAnimation.gradientScroll("&lA B", NamedTextColor.RED, NamedTextColor.RED, 1).frame(0);
        Component rainbow = TextAnimation.rainbow("&nab", 1).frame(0);

        assertThat(bold.decoration(TextDecoration.BOLD)).isEqualTo(TextDecoration.State.TRUE);
        assertThat(bold.children()).hasSize(1);
        assertThat(((TextComponent) bold.children().get(0)).content()).isEqualTo("A B");
        assertThat(rainbow.decoration(TextDecoration.UNDERLINED)).isEqualTo(TextDecoration.State.TRUE);
        assertThat(rainbow.children()).hasSize(2);
    }

    @Test
    void endlessHoldKeepsTheWholeText() {
        TextAnimation typing = TextAnimation.typewriter("Hi", 2, Integer.MAX_VALUE);

        assertThat(plain(typing, 1)).isEqualTo("H");
        assertThat(plain(typing, 2)).isEqualTo("Hi");
        assertThat(plain(typing, 1_000_000)).isEqualTo("Hi");
    }

    @Test
    void emojiAreNeverCutInHalf() {
        String text = "a\ud83d\ude00b";
        TextAnimation typing = TextAnimation.typewriter(text, 1, 1);
        Component wave = TextAnimation.gradientScroll(text, NamedTextColor.RED, NamedTextColor.BLUE, 1).frame(0);

        assertThat(typing.frameCount()).isEqualTo(3);
        assertThat(plain(typing, 1)).isEqualTo("a\ud83d\ude00");
        assertThat(wave.children()).extracting(part -> ((TextComponent) part).content()).containsExactly("a", "\ud83d\ude00b");
    }

    private static String plain(TextAnimation animation, long tick) {
        return ColorUtils.stripColor(animation.frame(tick));
    }
}
