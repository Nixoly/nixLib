package dev.nixoly.nixlib.messages;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.MockPlugin;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import dev.nixoly.nixlib.utils.ColorUtils;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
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
        language[0] = "en";
        assertThat(plain(messages.get(player, "percent", "count", 3))).isEqualTo("3 of 100% (%missing%)");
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
}
