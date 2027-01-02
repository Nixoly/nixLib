package dev.nixoly.nixlib.config;

import dev.nixoly.nixlib.config.template.SyncOptions;
import org.assertj.core.util.Throwables;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConfigFileTest {

    private static final String TEMPLATE = """
            # How long a fight lasts
            combat-time: 15s
            limit: 3
            worlds:
              - spawn
            rewards:
              first:
                money: 100
            config-version: 1.1.0
            """;

    @TempDir
    Path dir;
    private Path file;

    @BeforeEach
    void setUp() {
        file = dir.resolve("config.yml");
    }

    @Test
    void writesTheTemplateOnFirstLoad() throws IOException {
        ConfigFile config = load();

        assertThat(Files.readString(file)).contains("# How long a fight lasts");
        assertThat(config.view().getInt("limit", 0)).isEqualTo(3);
        assertThat(config.view().getDuration("combat-time", Duration.ZERO)).isEqualTo(Duration.ofSeconds(15));
        assertThat(config.view().getStringList("worlds")).containsExactly("spawn");
        assertThat(config.view().section("rewards.first").getDouble("money", 0D)).isEqualTo(100D);
        assertThat(config.view().keys("rewards")).containsExactly("first");
    }

    @Test
    void olderFilesKeepTheirValuesAndLeaveABackup() throws IOException {
        Files.writeString(file, "limit: 9\nconfig-version: 1.0.0\n");

        ConfigFile config = load();

        assertThat(config.view().getInt("limit", 0)).isEqualTo(9);
        assertThat(config.view().getString("combat-time", "")).isEqualTo("15s");
        assertThat(dir.resolve("config.1.0.0.bak")).hasContent("limit: 9\nconfig-version: 1.0.0\n");
    }

    @Test
    void brokenFileFallsBackToDefaultsWithoutBeingOverwritten() throws IOException {
        Files.writeString(file, "limit: [oops\n");

        ConfigFile config = load();

        assertThat(config.view().getInt("limit", 0)).isEqualTo(3);
        assertThat(Files.readString(file)).isEqualTo("limit: [oops\n");
        assertThat(dir.resolve("config.broken.bak")).exists();
    }

    @Test
    void failedReloadKeepsTheOldValues() throws IOException {
        ConfigFile config = load();
        List<Integer> seen = new ArrayList<>();
        config.onReload(view -> seen.add(view.getInt("limit", 0)));

        Files.writeString(file, Files.readString(file).replace("limit: 3", "limit: 7"));
        config.reload();
        Files.writeString(file, "limit: {");
        assertThatThrownBy(config::reload).isInstanceOf(ConfigException.class);

        assertThat(seen).containsExactly(7);
        assertThat(config.view().getInt("limit", 0)).isEqualTo(7);
    }

    @Test
    void savedChangesKeepCommentsAndDoNotTouchOldViews() throws IOException {
        ConfigFile config = load();
        ConfigView before = config.view();

        config.set("rewards.first.money", 250);
        config.save();

        assertThat(before.getInt("rewards.first.money", 0)).isEqualTo(100);
        assertThat(load().view().getInt("rewards.first.money", 0)).isEqualTo(250);
        assertThat(Files.readString(file)).contains("# How long a fight lasts");
    }

    @Test
    void ownCommentsSurviveEveryLoad() throws IOException {
        load();
        String own = "# agreed with the staff\n" + Files.readString(file).replace("limit: 3", "limit: 7 # was 3");
        Files.writeString(file, own);

        ConfigFile config = load();
        config.reload();

        assertThat(config.view().getInt("limit", 0)).isEqualTo(7);
        assertThat(Files.readString(file)).isEqualTo(own);
    }

    @Test
    void unusableValuesUseTheFallback() {
        ConfigView view = new ConfigView(Map.of("limit", "many", "unit", "seconds", "delay", 1.5, "pause", "2.50"));

        assertThat(view.getInt("limit", 4)).isEqualTo(4);
        assertThat(view.getEnum("unit", TimeUnit.DAYS)).isEqualTo(TimeUnit.SECONDS);
        assertThat(view.getDuration("delay", Duration.ZERO)).isEqualTo(Duration.ofMillis(1500));
        assertThat(view.getDuration("pause", Duration.ZERO)).isEqualTo(Duration.ofMillis(2500));
        assertThat(view.section("limit").isEmpty()).isTrue();
    }

    private ConfigFile load() {
        return ConfigFile.load(file, TEMPLATE, SyncOptions.create());
    }

    @Test
    void migrationSeesTheOldFileAndTheBackupKeepsIt() throws IOException {
        String old = "max: 9\nconfig-version: 1.0.0\n";
        Files.writeString(file, old);

        ConfigFile config = ConfigFile.load(file, TEMPLATE, SyncOptions.create()
                .migrate((user, template) -> user.replace("max:", "limit:")));

        assertThat(config.view().getInt("limit", 0)).isEqualTo(9);
        assertThat(dir.resolve("config.1.0.0.bak")).hasContent(old);
    }

    @Test
    void migrationCanStartOver() throws IOException {
        Files.writeString(file, "limit: 9\nconfig-version: 1.0.0\n");

        ConfigFile config = ConfigFile.load(file, TEMPLATE, SyncOptions.create().migrate((user, template) -> null));

        assertThat(config.view().getInt("limit", 0)).isEqualTo(3);
        assertThat(Files.readString(file)).contains("limit: 3");
        assertThat(dir.resolve("config.1.0.0.bak")).exists();
    }

    @Test
    void secretsStayOutOfBackupsAndErrors() throws IOException {
        SyncOptions options = SyncOptions.create().secret("money", "first.limit");
        Files.writeString(file, "# mine\nlimit: 9\nrewards:\n  first:\n    money: 4711\nconfig-version: 1.0.0\n");

        ConfigFile config = ConfigFile.load(file, TEMPLATE, options);

        assertThat(config.view().getInt("rewards.first.money", 0)).isEqualTo(4711);
        assertThat(Files.readString(dir.resolve("config.1.0.0.bak"))).contains("# mine", "limit: 9", "money: hidden")
                .doesNotContain("4711");

        Files.writeString(file, "limit: 1\nmoney: *4711\n");
        assertThatThrownBy(config::reload).hasMessageContaining("line 2")
                .satisfies(error -> assertThat(Throwables.getStackTrace(error)).doesNotContain("4711"));
        assertThat(ConfigFile.load(file, TEMPLATE, options).view().getInt("limit", 0)).isEqualTo(3);
        assertThat(dir.resolve("config.broken.bak")).doesNotExist();
    }

    @Test
    void errorsNameFileLineAndProblem() throws IOException {
        ConfigFile config = load();
        Files.writeString(file, "limit: 1\npassword: hunter2: x\n");

        assertThatThrownBy(config::reload).isInstanceOf(ConfigException.class)
                .hasMessage(file + ": invalid yaml in user config: mapping values are not allowed here at line 2, column 18");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "combat-time: 15s\nlimit: 3\nworlds:\n  - spawn\nrewards:\nfirst:\n  money: 4711\nconfig-version: 1.1.0\n",
            "combat-time: 15s\nlimit: 3\nworlds: lobby, arena\nrewards:\n  first:\n    money: 100\nconfig-version: 1.1.0\n",
            "combat-time: 15s\nlimt: 9\nworlds:\n  - spawn\nrewards:\n  first:\n    money: 100\nconfig-version: 1.1.0\n",
            "# agreed with the staff\ncombat-time: 15s\nlimit: 3\nworlds:\n  - spawn\nconfig-version: 1.1.0\n",
            "\uFEFF# agreed with the staff\ncombat-time: 15s\nlimit: 3\nworlds:\n  - spawn\nconfig-version: 1.1.0\n",
            "combat-time: 15s\nlimit: 9\nlimits: 4\nworlds:\n  - spawn\nrewards:\n  first:\n    money: 100\nconfig-version: 1.2.0\n"
    })
    void whatARewriteWouldLoseStaysInACopy(String own) throws IOException {
        Files.writeString(file, own);

        load();

        assertThat(Files.readString(file)).isNotEqualTo(own);
        assertThat(dir.resolve("config.old.bak")).hasContent(own);
    }

    @Test
    void fillingInAMissingKeyNeedsNoCopy() throws IOException {
        Files.writeString(file, "limit: 9\nworlds: [0x10, yes]\nconfig-version: 1.1.0\n");

        load();

        assertThat(Files.readString(file)).contains("limit: 9", "combat-time: 15s", "- 0x10", "- yes");
        assertThat(dir.toFile().list()).containsExactly("config.yml");
    }

    @Test
    void aFileOfANewerVersionNeedsNoCopyWhenNothingIsLost() throws IOException {
        for (SyncOptions options : List.of(SyncOptions.create(), SyncOptions.create().secret("rewards.first.money"))) {
            Files.writeString(file, "limit: 9\nrewards:\n  first:\n    money: 4711\nconfig-version: 1.2.0\n");

            ConfigFile config = ConfigFile.load(file, TEMPLATE, options);

            assertThat(config.view().getInt("rewards.first.money", 0)).isEqualTo(4711);
            assertThat(Files.readString(file)).contains("limit: 9", "money: 4711", "combat-time: 15s", "config-version: 1.1.0");
            assertThat(dir.toFile().list()).containsExactly("config.yml");
        }
    }

    @Test
    void savingKeepsWhatWasEditedMeanwhile() throws IOException {
        ConfigFile config = load();
        String edited = Files.readString(file).replace("money: 100", "money: 4711");
        Files.writeString(file, edited);

        config.set("limit", 5);
        config.save();

        assertThat(Files.readString(file)).contains("limit: 5", "money: 100");
        assertThat(dir.resolve("config.old.bak")).hasContent(edited);

        Files.writeString(file, "limit: [oops\n");
        config.save();
        assertThat(dir.resolve("config.old.bak")).hasContent("limit: [oops\n");
    }

    @Test
    void filesWithSecretsAreLeftAloneInsteadOfLosingAValue() throws IOException {
        SyncOptions options = SyncOptions.create().secret("rewards.first.money");
        String own = "limit: 9\nrewards:\nfirst:\n  money: 4711\nconfig-version: 1.1.0\n";
        Files.writeString(file, own);

        ConfigFile config = ConfigFile.load(file, TEMPLATE, options);

        assertThat(config.view().getInt("limit", 0)).isEqualTo(9);
        assertThat(config.view().getInt("rewards.first.money", 0)).isEqualTo(100);
        assertThat(Files.readString(file)).isEqualTo(own);

        Files.writeString(file, own.replace("4711", "4712"));
        assertThatThrownBy(config::save).isInstanceOf(ConfigException.class).hasMessageContaining("reload");
        assertThat(Files.readString(file)).contains("4712");
        assertThat(dir.toFile().list()).containsExactly("config.yml");
    }

    @Test
    void aMigrationMayRewriteAFileWithSecrets() throws IOException {
        SyncOptions options = SyncOptions.create().secret("rewards.first.money")
                .migrate((user, template) -> user.replace("world: lobby", "worlds: [lobby]"));
        Files.writeString(file, "world: lobby\nlimit: 9\nconfig-version: 1.1.0\n");

        ConfigFile config = ConfigFile.load(file, TEMPLATE, options);

        assertThat(config.view().getStringList("worlds")).containsExactly("lobby");
        assertThat(Files.readString(file)).contains("- lobby", "limit: 9", "combat-time: 15s");
    }

    @Test
    void valuesAreUsedEvenWhenTheFileCannotBeRewritten() throws IOException {
        Path unwritable = dir.resolve("c".repeat(240) + ".yml");
        Files.writeString(unwritable, "limit: 9\nconfig-version: 1.1.0\n");

        ConfigFile config = ConfigFile.load(unwritable, TEMPLATE, SyncOptions.create());

        assertThat(config.view().getInt("limit", 0)).isEqualTo(9);
        assertThat(config.view().getString("combat-time", "")).isEqualTo("15s");
        assertThat(config.reload().getInt("limit", 0)).isEqualTo(9);
        assertThatThrownBy(config::save).isInstanceOf(ConfigException.class);

        Path missing = dir.resolve("m".repeat(240) + ".yml");
        assertThat(ConfigFile.load(missing, TEMPLATE, SyncOptions.create()).view().getInt("limit", 0)).isEqualTo(3);
    }
}
