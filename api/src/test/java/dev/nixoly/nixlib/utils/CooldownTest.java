package dev.nixoly.nixlib.utils;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class CooldownTest {

    @Test
    void tryAcquireBlocksUntilExpiry() throws Exception {
        Cooldown<String> cooldown = Cooldown.create();
        assertThat(cooldown.tryAcquire("a", Duration.ofMillis(80))).isTrue();
        assertThat(cooldown.tryAcquire("a", Duration.ofMillis(80))).isFalse();
        assertThat(cooldown.active("a")).isTrue();
        assertThat(cooldown.remainingMillis("a")).isPositive();
        assertThat(cooldown.tryAcquire("b", Duration.ofMillis(80))).isTrue();
        Thread.sleep(120);
        assertThat(cooldown.active("a")).isFalse();
        assertThat(cooldown.tryAcquire("a", Duration.ofMillis(80))).isTrue();
    }

    @Test
    void zeroDurationNeverBlocksAndPurgeDropsExpired() throws Exception {
        Cooldown<Integer> cooldown = Cooldown.create();
        assertThat(cooldown.tryAcquire(1, Duration.ZERO)).isTrue();
        assertThat(cooldown.tryAcquire(1, Duration.ZERO)).isTrue();
        cooldown.put(2, Duration.ofMillis(10));
        cooldown.put(3, Duration.ofMinutes(5));
        Thread.sleep(40);
        assertThat(cooldown.purge()).isEqualTo(1);
        assertThat(cooldown.size()).isEqualTo(1);
        cooldown.remove(3);
        assertThat(cooldown.active(3)).isFalse();
    }

    @Test
    void expiredEntriesDoNotPileUp() throws Exception {
        Cooldown<Integer> cooldown = Cooldown.create();
        for (int i = 0; i < 600; i++) {
            cooldown.tryAcquire(i, Duration.ofNanos(1));
        }
        Thread.sleep(2);
        for (int i = 600; i < 1100; i++) {
            cooldown.tryAcquire(i, Duration.ofNanos(1));
        }

        assertThat(cooldown.size()).isLessThan(600);
    }
}
