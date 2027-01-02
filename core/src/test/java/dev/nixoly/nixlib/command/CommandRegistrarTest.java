package dev.nixoly.nixlib.command;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.MockPlugin;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.scheduler.BukkitSchedulerMock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CommandRegistrarTest {

    private ResendingServer server;
    private MockPlugin plugin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock(new ResendingServer());
        plugin = MockBukkit.createMockPlugin("nixlib");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private CommandSpec spec() {
        return CommandSpec.builder("demo")
                .aliases(List.of("d", "demoz"))
                .onRoot(ctx -> {})
                .build();
    }

    private CommandSpec other() {
        return CommandSpec.builder("other").onRoot(ctx -> {}).build();
    }

    @Test
    void registersUnderLabelAndAliases() {
        CommandRegistrar.register(plugin, spec());

        assertThat(server.getCommandMap().getCommand("demo")).isInstanceOf(NixCommand.class);
        assertThat(server.getCommandMap().getCommand("d")).isInstanceOf(NixCommand.class);
        assertThat(server.getCommandMap().getCommand("demoz")).isInstanceOf(NixCommand.class);
    }

    @Test
    void registersNamespacedFallback() {
        CommandRegistrar.register(plugin, spec());

        assertThat(server.getCommandMap().getCommand("nixlib:demo")).isInstanceOf(NixCommand.class);
    }

    @Test
    void unregisterRemovesEverything() {
        CommandSpec spec = spec();
        CommandRegistrar.register(plugin, spec);

        CommandRegistrar.unregister(plugin, spec);

        assertThat(server.getCommandMap().getCommand("demo")).isNull();
        assertThat(server.getCommandMap().getCommand("d")).isNull();
    }

    @Test
    void reRegisterStaysResolvable() {
        CommandRegistrar.register(plugin, spec());
        CommandRegistrar.register(plugin, spec());

        assertThat(server.getCommandMap().getCommand("demo")).isInstanceOf(NixCommand.class);
    }

    @Test
    void commandsOfOneTickAreSentToThePlayersTogether() {
        CommandRegistrar.register(plugin, spec());
        CommandRegistrar.register(plugin, other());
        assertThat(server.resends).isZero();

        server.getScheduler().performTicks(3);
        assertThat(server.resends).isEqualTo(1);

        CommandRegistrar.unregister(plugin, spec());
        CommandRegistrar.unregister(plugin, other());
        server.getScheduler().performTicks(3);
        assertThat(server.resends).isEqualTo(2);
    }

    @Test
    void removingAnUnknownCommandSendsNothing() {
        CommandRegistrar.register(plugin, spec());
        server.getScheduler().performOneTick();

        CommandRegistrar.unregister(plugin, other());
        server.getScheduler().performTicks(3);

        assertThat(server.resends).isEqualTo(1);
    }

    @Test
    void aDisabledPluginDoesNotWaitForATick() {
        CommandRegistrar.register(plugin, spec());
        server.getPluginManager().disablePlugin(plugin);

        CommandRegistrar.unregister(plugin, spec());

        assertThat(server.resends).isEqualTo(1);
    }

    @Test
    void nothingIsSentWhileTheServerStops() {
        CommandRegistrar.register(plugin, spec());
        server.getScheduler().performOneTick();
        server.stopping = true;
        server.getPluginManager().disablePlugin(plugin);

        CommandRegistrar.unregister(plugin, spec());

        assertThat(server.getCommandMap().getCommand("demo")).isNull();
        assertThat(server.resends).isEqualTo(1);
    }

    @Test
    void foliaWithoutItsModuleStillTakesCommands() {
        server.regionThreaded = true;
        try {
            assertThat(CommandRegistrar.register(plugin, spec())).isTrue();
        } finally {
            server.regionThreaded = false;
        }

        assertThat(server.getCommandMap().getCommand("demo")).isInstanceOf(NixCommand.class);
        assertThat(server.resends).isEqualTo(1);
    }

    static final class ResendingServer extends ServerMock {

        private int resends;
        private boolean stopping;
        private boolean regionThreaded;

        public void syncCommands() {
            resends++;
        }

        @Override
        public boolean isStopping() {
            return stopping || super.isStopping();
        }

        @Override
        public BukkitSchedulerMock getScheduler() {
            if (regionThreaded) {
                throw new UnsupportedOperationException();
            }
            return super.getScheduler();
        }
    }
}
