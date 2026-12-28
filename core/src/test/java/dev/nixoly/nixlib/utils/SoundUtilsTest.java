package dev.nixoly.nixlib.utils;

import be.seeseemelk.mockbukkit.MockBukkit;
import org.bukkit.Sound;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SoundUtilsTest {

    @BeforeEach
    void setUp() {
        MockBukkit.mock();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void everySoundIsFoundByItsKeyAndItsEnumName() {
        for (Sound sound : Sound.values()) {
            assertThat(SoundUtils.parseSound(sound.getKey().toString())).as(sound.name()).isEqualTo(sound);
            assertThat(SoundUtils.parseSound(sound.name())).as(sound.name()).isEqualTo(sound);
        }
    }

    @Test
    void acceptsLooseSpelling() {
        assertThat(SoundUtils.parseSound(" block-respawn_anchor_set_spawn ")).isEqualTo(Sound.BLOCK_RESPAWN_ANCHOR_SET_SPAWN);
        assertThat(SoundUtils.parseSound("minecraft:ui.button.click")).isEqualTo(Sound.UI_BUTTON_CLICK);
    }

    @Test
    void unknownNamesUseTheFallback() {
        assertThat(SoundUtils.parseSound("no such sound")).isNull();
        assertThat(SoundUtils.parseSound("", Sound.UI_BUTTON_CLICK)).isEqualTo(Sound.UI_BUTTON_CLICK);
        assertThat(SoundUtils.parseSound("NOPE", Sound.UI_BUTTON_CLICK)).isEqualTo(Sound.UI_BUTTON_CLICK);
    }
}
