package dev.nixoly.nixlib.config;

import dev.nixoly.nixlib.config.template.SyncOptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
        ConfigView view = new ConfigView(Map.of("limit", "many", "unit", "seconds", "delay", 1.5));

        assertThat(view.getInt("limit", 4)).isEqualTo(4);
        assertThat(view.getEnum("unit", TimeUnit.DAYS)).isEqualTo(TimeUnit.SECONDS);
        assertThat(view.getDuration("delay", Duration.ZERO)).isEqualTo(Duration.ofMillis(1500));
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
        assertThatThrownBy(config::reload).hasMessageContaining("line 2").hasMessageNotContaining("4711")
                .hasRootCauseInstanceOf(ConfigException.class);
        assertThat(ConfigFile.load(file, TEMPLATE, options).view().getInt("limit", 0)).isEqualTo(3);
        assertThat(dir.resolve("config.broken.bak")).doesNotExist();
    }
}
