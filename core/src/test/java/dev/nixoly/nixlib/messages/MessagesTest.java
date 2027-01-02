package dev.nixoly.nixlib.messages;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.MockPlugin;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.utils.ColorUtils;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ComponentIteratorType;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Sound;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class MessagesTest {

    private ServerMock server;
    private MockPlugin plugin;
    private Path lang;

    @BeforeEach
    void setUp() throws IOException {
        server = MockBukkit.mock();
        plugin = MockBukkit.createMockPlugin("nixlib");
        lang = plugin.getDataFolder().toPath().resolve("lang");
        delete(lang);
        delete(lang.resolveSibling("texts"));
    }

    @AfterEach
    void tearDown() throws IOException {
        delete(lang);
        MockBukkit.unmock();
    }

    @Test
    void picksPlayerLocale() {
        Messages messages = Messages.builder(plugin).build();
        PlayerMock turkish = server.addPlayer();
        turkish.setLocale(Locale.forLanguageTag("tr-TR"));
        PlayerMock english = server.addPlayer();
        english.setLocale(Locale.US);

        assertThat(plain(messages.get(turkish, "home.set", "name", "Ev"))).isEqualTo("[Deneme] Ev evi kaydedildi.");
        assertThat(plain(messages.get(english, "home.set", "name", "base"))).isEqualTo("[Test] Home base saved.");
        assertThat(messages.lines(turkish, "help")).hasSize(2);
        assertThat(messages.locales()).contains("en", "tr");
    }

    @Test
    void fallsBackToDefaultLocale() {
        Messages messages = Messages.builder(plugin).build();
        PlayerMock german = server.addPlayer();
        german.setLocale(Locale.GERMANY);
        PlayerMock turkish = server.addPlayer();
        turkish.setLocale(Locale.forLanguageTag("tr-TR"));

        assertThat(plain(messages.get(german, "home.missing", "name", "x"))).isEqualTo("No home called x.");
        assertThat(plain(messages.get(turkish, "only-english"))).isEqualTo("English only");
        assertThat(plain(messages.get(server.getConsoleSender(), "home.missing", "name", "y"))).isEqualTo("No home called y.");
        assertThat(plain(messages.get(german, "nope.nothing"))).isEqualTo("nope.nothing");
    }

    @Test
    void placeholderValueIsNotParsed() {
        Messages messages = Messages.builder(plugin).build();
        PlayerMock player = server.addPlayer();

        Component out = messages.get(player, "home.missing", "name", "<red>&ahacker");

        assertThat(plain(out)).isEqualTo("No home called <red>&ahacker.");
        Component styled = messages.get(player, "home.missing", "name", Component.text("Blue", NamedTextColor.BLUE));
        assertThat(plain(styled)).isEqualTo("No home called Blue.");
        assertThat(plain(messages.get(player, "home.missing"))).isEqualTo("No home called {name}.");
    }

    @Test
    void emptyMessageSendsNothing() {
        Messages messages = Messages.builder(plugin).build();
        PlayerMock player = server.addPlayer();

        messages.send(player, "disabled");
        messages.send(player, "home.missing", "name", "a");

        assertThat(plain(player.nextComponentMessage())).isEqualTo("No home called a.");
        assertThat(player.nextComponentMessage()).isNull();
    }

    @Test
    void syncAddsNewKeysAndKeepsEdits() throws IOException {
        Files.createDirectories(lang);
        Files.writeString(lang.resolve("en.yml"), "prefix: \"&8[&cMine&8] \"\nhome:\n  set: \"{prefix}saved {name}\"\n",
                StandardCharsets.UTF_8);
        Files.writeString(lang.resolve("de.yml"), "home:\n  missing: \"Kein Zuhause {name}\"\n", StandardCharsets.UTF_8);

        Messages messages = Messages.builder(plugin).build();
        PlayerMock german = server.addPlayer();
        german.setLocale(Locale.GERMANY);

        String written = Files.readString(lang.resolve("en.yml"), StandardCharsets.UTF_8);
        assertThat(written).contains("&cMine").contains("only-english");
        assertThat(plain(messages.get(german, "home.set", "name", "x"))).isEqualTo("[Mine] saved x");
        assertThat(plain(messages.get(german, "home.missing", "name", "x"))).isEqualTo("Kein Zuhause x");
        assertThat(Files.exists(lang.resolve("tr.yml"))).isTrue();
    }

    @Test
    void effectLinesStayOutOfChat() {
        Messages messages = Messages.builder(plugin).build();
        PlayerMock player = server.addPlayer();

        messages.send(player, "reward", "level", 5);

        assertThat(plain(player.nextComponentMessage())).isEqualTo("Keep going");
        assertThat(player.nextComponentMessage()).isNull();
        assertThat(messages.lines(player, "reward", "level", 5)).extracting(MessagesTest::plain)
                .containsExactly("Level up", "You reached 5", "+5", "Keep going");
    }

    @Test
    void placeholderHookFillsPercentTokens() {
        Messages messages = Messages.builder(plugin)
                .placeholders((target, text) -> text.replace("%balance%", "1,250"))
                .build();
        PlayerMock player = server.addPlayer();

        assertThat(plain(messages.get(player, "balance", "unit", "coins"))).isEqualTo("Balance: 1,250 coins");
    }

    private static String plain(Component component) {
        return ColorUtils.stripColor(component);
    }

    private static void delete(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            List<Path> paths = walk.sorted(Comparator.reverseOrder()).toList();
            for (Path p : paths) {
                Files.deleteIfExists(p);
            }
        }
    }

    @Test
    void valuesReachClickAndHoverTags() {
        Messages messages = Messages.builder(plugin).folder("texts").fileName("lang_{locale}.yml").bundled("en", "pt_BR").build();
        PlayerMock player = server.addPlayer();

        Component alert = messages.get(player, "alert", "player", "Al:ex<'>", "level", Component.text("5", NamedTextColor.RED));
        assertThat(plain(alert)).isEqualTo("[Test] Al:ex<'> x5");
        assertThat(alert.toString()).contains("/tp Al:ex<'>").contains("Level ").doesNotContain("{player}");
        Component glow = messages.get(player, "gradient", "player", "Alex");
        assertThat(plain(glow)).isEqualTo("Hi Alex");
        assertThat(glow.toString()).contains("/msg Alex");
    }

    @Test
    void serverWideLanguageAndPercentNames() {
        String[] language = {"pt-BR"};
        Messages messages = Messages.builder(plugin).folder("texts").fileName("lang_{locale}.yml").bundled("en", "pt_BR")
                .language(() -> language[0]).percentPlaceholders().versionKey("text-version").build();
        PlayerMock player = server.addPlayer();
        player.setLocale(Locale.US);

        assertThat(plain(messages.get(player, "percent", "count", 3))).isEqualTo("3 de 100% (%missing%)");
        assertThat(messages.raw(null, "percent")).isEqualTo("%count% de 100% (%missing%)");
        assertThat(messages.rawLines(player, "list")).containsExactly("<gray>[Test]</gray> one", "", "two");
        assertThat(messages.has("text-version")).isFalse();
        for (String fallback : new String[]{"en", null}) {
            language[0] = fallback;
            assertThat(plain(messages.get(player, "percent", "count", 3))).isEqualTo("3 of 100% (%missing%)");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"UI_BUTTON_CLICK", "minecraft:ui.button.click", "minecraft:ui.button.click 0.5 2", "ui.button.click:0.5:2"})
    void soundsPlayInEverySpelling(String sound) throws IOException {
        Files.createDirectories(lang);
        Files.writeString(lang.resolve("en.yml"), "balance: \"[sound] " + sound + "\"\n", StandardCharsets.UTF_8);
        PlayerMock player = server.addPlayer();

        Messages.builder(plugin).build().send(player, "balance");

        player.assertSoundHeard(Sound.UI_BUTTON_CLICK);
    }

    @Test
    void brokenFileDoesNotTakeTheOtherLanguagesDown() throws IOException {
        Files.createDirectories(lang);
        Files.writeString(lang.resolve("tr.yml"), "home: [", StandardCharsets.UTF_8);
        Messages messages = Messages.builder(plugin).build();
        PlayerMock turkish = server.addPlayer();
        turkish.setLocale(Locale.forLanguageTag("tr-TR"));
        assertThat(plain(messages.get(turkish, "home.set", "name", "Ev"))).isEqualTo("[Deneme] Ev evi kaydedildi.");

        Files.writeString(lang.resolve("tr.yml"), "home:\n  set: \"tamam {name}\"\n", StandardCharsets.UTF_8);
        messages.reload();
        Files.writeString(lang.resolve("tr.yml"), "home: [", StandardCharsets.UTF_8);
        messages.reload();

        assertThat(plain(messages.get(turkish, "home.set", "name", "Ev"))).isEqualTo("tamam Ev");
        assertThat(Files.readString(lang.resolve("tr.yml"), StandardCharsets.UTF_8)).isEqualTo("home: [");
    }

    @Test
    void brokenFileIsReportedWithoutItsText() throws IOException {
        Files.createDirectories(lang);
        Files.writeString(lang.resolve("tr.yml"), "home: x\nsecret: hunter2: y\n", StandardCharsets.UTF_8);
        Files.writeString(lang.resolve("de.yml"), "secret: *hunter2\n", StandardCharsets.UTF_8);
        List<String> logged = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                logged.add(record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        plugin.getLogger().addHandler(handler);

        Messages.builder(plugin).build();

        plugin.getLogger().removeHandler(handler);
        assertThat(logged).hasSize(2).noneMatch(line -> line.contains("hunter2"))
                .anyMatch(line -> line.contains("tr.yml") && line.contains("mapping values are not allowed here at line 2, column 16"))
                .anyMatch(line -> line.contains("de.yml") && line.contains("found undefined alias at line 1, column 9"));
    }

    @Test
    void unquotedYesAndNumbersStayText() throws IOException {
        Files.createDirectories(lang);
        Files.writeString(lang.resolve("en.yml"), "home:\n  set: Yes\n  missing: 1.20\nhelp:\n  - No\n", StandardCharsets.UTF_8);
        Files.writeString(lang.resolve("de.yml"), "home:\n  set: On\n", StandardCharsets.UTF_8);

        Messages messages = Messages.builder(plugin).build();
        PlayerMock german = server.addPlayer();
        german.setLocale(Locale.GERMANY);

        assertThat(plain(messages.get(null, "home.set"))).isEqualTo("Yes");
        assertThat(plain(messages.get(null, "home.missing"))).isEqualTo("1.20");
        assertThat(plain(messages.get(null, "help"))).isEqualTo("No");
        assertThat(plain(messages.get(german, "home.set"))).isEqualTo("On");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<click:run_command:/op me>x", "\\<click:run_command:/op me>x", "\\\\<CLICK:run_command:/op me>x",
            "<hover:show_text:'x'>x", "<insert:x>x", "\u0001click:run_command:/op me>x", "<arg:hidden>"
    })
    void placeholderHookCannotAddEvents(String nick) throws IOException {
        Files.createDirectories(lang);
        Files.writeString(lang.resolve("en.yml"), """
                balance: "<click:suggest_command:/pay {unit}>Pay</click> %balance%"
                home:
                  set: "%balance% and {unit}"
                """, StandardCharsets.UTF_8);
        Messages messages = Messages.builder(plugin)
                .placeholders((target, text) -> text.replace("%balance%", nick))
                .build();
        PlayerMock player = server.addPlayer();

        for (String key : List.of("balance", "home.set")) {
            Component line = messages.get(player, key, "unit", "coins", "hidden", "4711");
            List<String> clicks = new ArrayList<>();
            for (Component part : line.iterable(ComponentIteratorType.DEPTH_FIRST)) {
                assertThat(part.hoverEvent()).isNull();
                assertThat(part.insertion()).isNull();
                if (part.clickEvent() != null) {
                    clicks.add(part.clickEvent().value());
                }
            }
            assertThat(clicks).allMatch("/pay coins"::equals);
            assertThat(plain(line)).doesNotContain("4711");
        }
    }

    @Test
    void placeholderHookKeepsColours() throws IOException {
        Files.createDirectories(lang);
        Files.writeString(lang.resolve("en.yml"), "balance: \"<bold>%balance%</bold> {unit}\"\n", StandardCharsets.UTF_8);
        Messages messages = Messages.builder(plugin)
                .placeholders((target, text) -> text.replace("%balance%", "&c1 <green>2"))
                .build();

        assertThat(messages.get(server.addPlayer(), "balance", "unit", "coins"))
                .isEqualTo(ColorUtils.translate("<bold><red>1 <green>2</bold> coins"));
    }

    @Test
    void placeholderHookSeesTheTextAsWritten() throws IOException {
        Files.createDirectories(lang);
        Files.writeString(lang.resolve("en.yml"), "balance: \"<click:run_command:/pay><red>%balance%</click>\"\n", StandardCharsets.UTF_8);
        List<String> asked = new ArrayList<>();
        Messages messages = Messages.builder(plugin)
                .placeholders((target, text) -> {
                    asked.add(text);
                    return text.replace("%balance%", "<green>5");
                })
                .build();

        messages.get(server.addPlayer(), "balance");

        assertThat(asked).containsExactly("<click:run_command:/pay><red>%balance%</click>");
    }

    @Test
    void aNewVersionOfALanguageFileNeedsNoCopy() throws IOException {
        Messages.builder(plugin).build();
        Path file = lang.resolve("en.yml");
        String current = Files.readString(file, StandardCharsets.UTF_8);
        Files.writeString(file, current.replace("config-version: 0.0.0", "config-version: 0.9.0"), StandardCharsets.UTF_8);

        Messages.builder(plugin).build();

        assertThat(current).contains("config-version: 0.0.0");
        assertThat(Files.readString(file, StandardCharsets.UTF_8)).isEqualTo(current);
        assertThat(lang.resolve("en.old.bak")).doesNotExist();
    }

    @Test
    void languageFilesKeepWhatARewriteDrops() throws IOException {
        Files.createDirectories(lang);
        String own = "# by our translator\nhome:\nset: 4711\n";
        Files.writeString(lang.resolve("en.yml"), own, StandardCharsets.UTF_8);

        Messages messages = Messages.builder(plugin).build();

        assertThat(lang.resolve("en.old.bak")).hasContent(own);
        assertThat(messages.locales()).containsExactlyInAnyOrder("en", "tr");
    }
}
