package dev.nixoly.nixlib.utils;

import org.bukkit.Particle;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ParticleUtilsTest {

    @Test
    void readsNamesFromBothSidesOfTheRename() {
        assertThat(ParticleUtils.parseParticle("REDSTONE")).isEqualTo(Particle.REDSTONE);
        assertThat(ParticleUtils.parseParticle("dust")).isEqualTo(Particle.REDSTONE);
        assertThat(ParticleUtils.parseParticle("minecraft:enchant")).isEqualTo(Particle.ENCHANTMENT_TABLE);
        assertThat(ParticleUtils.parseParticle("splash")).isEqualTo(Particle.WATER_SPLASH);
    }

    @Test
    void everyParticleKeepsItsOwnName() {
        for (Particle particle : Particle.values()) {
            assertThat(ParticleUtils.parseParticle(particle.name())).isEqualTo(particle);
        }
    }

    @Test
    void unknownNamesUseTheFallback() {
        assertThat(ParticleUtils.parseParticle("sparkles")).isNull();
        assertThat(ParticleUtils.parseParticle(" ", Particle.FLAME)).isEqualTo(Particle.FLAME);
    }
}
