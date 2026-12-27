package dev.nixoly.nixlib;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledForJreRange;
import org.junit.jupiter.api.condition.JRE;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class NixLibTest {

    @Test
    @EnabledForJreRange(min = JRE.JAVA_21)
    void ioRunsOnNamedVirtualThreads() throws Exception {
        ExecutorService io = NixLib.virtualThreads("Shop");

        String thread = io.submit(() -> Thread.currentThread().toString()).get(5, TimeUnit.SECONDS);
        io.shutdown();

        assertThat(thread).startsWith("VirtualThread").contains("Shop-io-1");
        assertThat(io.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
    }
}
