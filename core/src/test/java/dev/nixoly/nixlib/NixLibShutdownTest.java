package dev.nixoly.nixlib;

import be.seeseemelk.mockbukkit.MockBukkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class NixLibShutdownTest {

    private NixLib lib;

    @BeforeEach
    void setUp() {
        MockBukkit.mock();
        lib = NixLib.bootstrap(MockBukkit.createMockPlugin());
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void aHookThatCannotLoadItsClassesDoesNotStopTheRest() {
        AtomicBoolean saved = new AtomicBoolean();
        lib.onShutdown(() -> {
            throw new NoClassDefFoundError("replaced jar");
        });
        lib.onShutdown(() -> saved.set(true));

        NixLib.shutdown();

        assertThat(saved).isTrue();
        assertThat(lib.io().isTerminated()).isTrue();
        assertThat(NixLib.isBootstrapped()).isFalse();
    }
}
