package dev.nixoly.nixlib.command;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommandUtils;
import org.bukkit.command.PluginIdentifiableCommand;
import org.bukkit.command.SimpleCommandMap;
import org.bukkit.entity.Player;
import org.bukkit.help.GenericCommandHelpTopic;
import org.bukkit.help.HelpMap;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class BrigadierLabelsTest {

    private final Map<Plugin, BrigadierLabels> plugins = new LinkedHashMap<>();
    private PaperCommandMap map;
    private Plugin core;
    private Plugin mist;

    @BeforeEach
    void setUp() {
        MockBukkit.mock();
        map = new PaperCommandMap();
        core = plugin("Core");
        mist = plugin("Mist");
        map.addVanilla();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void labelAndAliasesReplaceVanillaAgainAfterADatapackReload() {
        claim(core, "gamemode", "gm", "tp");

        publish();
        assertThat(owners("gamemode", "gm", "tp", "core:tp")).containsOnly("Core");

        reload();
        assertThat(owners("gamemode", "gm", "tp", "core:tp")).containsOnly("Core");
    }

    @Test
    void theFirstPluginKeepsALabelThatTwoPluginsWant() {
        assertThat(claim(core, "spawn", "mist")).isTrue();
        assertThat(claim(mist, "spawn", "mist", "hub")).isFalse();

        publish();
        reload();

        assertThat(owners("spawn", "mist", "core:mist")).containsOnly("Core");
        assertThat(owners("hub", "mist:spawn", "mist:mist")).containsOnly("Mist");
    }

    @Test
    void aCommandRegisteredWhileTheServerRunsDoesNotTakeLabelsFromOtherPlugins() {
        claim(core, "shop", "market");
        publish();

        assertThat(claim(mist, "shop", "market", "bazaar")).isFalse();
        assertThat(owners("shop", "market")).containsOnly("Core");
        assertThat(owners("bazaar", "mist:shop", "mist:market")).containsOnly("Mist");

        reload();
        assertThat(owners("shop", "market")).containsOnly("Core");
        assertThat(owners("bazaar", "mist:shop", "mist:market")).containsOnly("Mist");
    }

    @Test
    void aLabelTakenFromTheMapStaysTakenAndTheOthersStayReachable() {
        claim(core, "shop", "market");
        publish();
        map.getKnownCommands().put("shop", new Stub("shop", "commands.yml"));

        reload();

        assertThat(owners("shop")).containsOnly("commands.yml");
        assertThat(owners("core:shop", "market", "core:market")).containsOnly("Core");
    }

    @Test
    void anAliasTakenFromTheMapStaysReachableUnderThePluginName() {
        claim(core, "shop", "market");
        publish();
        map.getKnownCommands().put("market", new Stub("market", "commands.yml"));

        reload();

        assertThat(owners("market")).containsOnly("commands.yml");
        assertThat(owners("shop", "core:shop", "core:market")).containsOnly("Core");
    }

    @Test
    void theEntryInTheOwnPluginYmlGivesWay() {
        map.register("core", PluginCommandUtils.createPluginCommand("bank", core));
        claim(core, "bank");

        publish();

        assertThat(owners("bank")).containsOnly("Core");
    }

    @Test
    void removedCommandsDoNotComeBack() {
        claim(core, "shop", "market");
        publish();

        assertThat(plugins.get(core).remove("Shop")).isTrue();
        reload();

        assertThat(map.getKnownCommands()).doesNotContainKeys("shop", "market", "core:shop", "core:market");
    }

    @Test
    void helpListsACommandOnlyForThoseWhoMayUseIt() {
        HelpMap help = MockBukkit.getMock().getHelpMap();
        PlayerMock steve = MockBukkit.getMock().addPlayer();
        plugins.get(core).claim(core, map, new NixCommand(
                CommandSpec.builder("shop").aliases(List.of("market")).permission("shop.use").build()));
        claim(mist, "spawn");
        publish();
        map.getKnownCommands().forEach((name, command) -> help.addTopic(new GenericCommandHelpTopic(new Stub(name, ""))));

        plugins.forEach((plugin, labels) -> labels.restrictHelp(plugin, help));

        assertThat(listedIn(help, steve)).containsExactly("/spawn");
        steve.addAttachment(core, "shop.use", true);
        assertThat(listedIn(help, steve)).containsExactly("/market", "/shop", "/spawn");
    }

    private static List<String> listedIn(HelpMap help, Player player) {
        return Stream.of("/core:market", "/core:shop", "/market", "/mist:spawn", "/shop", "/spawn")
                .filter(name -> help.getHelpTopic(name).canSee(player)).toList();
    }

    private Plugin plugin(String name) {
        Plugin plugin = MockBukkit.createMockPlugin(name);
        plugins.put(plugin, new BrigadierLabels(command -> command instanceof Vanilla));
        return plugin;
    }

    private boolean claim(Plugin plugin, String label, String... aliases) {
        return plugins.get(plugin).claim(plugin, map, new NixCommand(
                CommandSpec.builder(label).description(plugin.getName()).aliases(List.of(aliases)).build()));
    }

    private void publish() {
        plugins.forEach((plugin, labels) -> labels.publish(plugin, map,
                (command, aliases) -> map.registerBrigadier(plugin, command.getName(), aliases)));
    }

    private void reload() {
        map.getKnownCommands().values().removeIf(command -> command instanceof Vanilla);
        map.addVanilla();
        publish();
    }

    private List<String> owners(String... names) {
        return Arrays.stream(names).map(map.getKnownCommands()::get).map(Command::getDescription).toList();
    }

    private static final class PaperCommandMap extends SimpleCommandMap {

        private PaperCommandMap() {
            super(MockBukkit.getMock());
        }

        @Override
        public boolean register(String label, String prefix, Command command) {
            boolean primary = put(label, prefix, command, false);
            command.getAliases().removeIf(alias -> !put(alias, prefix, command, true));
            return primary;
        }

        private boolean put(String label, String prefix, Command command, boolean alias) {
            knownCommands.put(prefix + ":" + label, command);
            Command current = knownCommands.get(label);
            if (current != null && !(current instanceof Vanilla) && (alias || current.getLabel().equals(label))) {
                return false;
            }
            knownCommands.put(label, command);
            return true;
        }

        private void registerBrigadier(Plugin plugin, String label, List<String> aliases) {
            String prefix = CommandRegistrar.fallbackPrefix(plugin) + ":";
            knownCommands.put(label, new Brigadier(label, plugin));
            knownCommands.put(prefix + label, new Brigadier(label, plugin));
            for (String alias : aliases) {
                for (String name : List.of(alias, prefix + alias)) {
                    Command current = knownCommands.get(name);
                    if (current == null || current instanceof Vanilla && !(current instanceof Brigadier)) {
                        knownCommands.put(name, new Brigadier(name, plugin));
                    }
                }
            }
        }

        private void addVanilla() {
            for (String label : List.of("gamemode", "tp")) {
                knownCommands.putIfAbsent(label, new Vanilla(label, "vanilla"));
            }
        }
    }

    private static class Stub extends Command {

        private Stub(String label, String owner) {
            super(label, owner, "", List.of());
            register(MockBukkit.getMock().getCommandMap());
        }

        @Override
        public boolean execute(CommandSender sender, String label, String[] args) {
            return true;
        }
    }

    private static class Vanilla extends Stub {

        private Vanilla(String label, String owner) {
            super(label, owner);
        }
    }

    private static final class Brigadier extends Vanilla implements PluginIdentifiableCommand {

        private final Plugin plugin;

        private Brigadier(String label, Plugin plugin) {
            super(label, plugin.getName());
            this.plugin = plugin;
        }

        @Override
        public Plugin getPlugin() {
            return plugin;
        }
    }
}
