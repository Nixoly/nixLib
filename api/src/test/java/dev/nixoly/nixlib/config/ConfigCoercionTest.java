package dev.nixoly.nixlib.config;

import dev.nixoly.nixlib.config.annotations.Path;
import dev.nixoly.nixlib.config.migration.MigrationRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ConfigCoercionTest {

    static final class Sample extends Config {
        @Path("lore") public List<String> lore = List.of("default");
        @Path("slots") public Set<Integer> slots = Set.of();
        @Path("prices") public Map<String, Double> prices = Map.of();
        @Path("limit") public int limit = 5;
        @Path("mode") public Mode mode = Mode.FAST;
    }

    enum Mode { FAST, SLOW_START }

    @Test
    void convertsCollectionElementsToTheDeclaredType() {
        Sample s = new Sample();
        s.loadFromString("""
                lore: [1, true, text]
                slots: ["10", 11]
                prices:
                  apple: 2
                """);

        assertThat(s.lore).containsExactly("1", "true", "text");
        assertThat(s.slots).containsExactly(10, 11);
        assertThat(s.prices).containsEntry("apple", 2.0);
    }

    @Test
    void rejectsNumbersThatDoNotFitTheField() {
        Sample s = new Sample();
        s.loadFromString("limit: 3000000000\n");

        assertThat(s.limit).isEqualTo(5);
        assertThat(s.warnings()).anyMatch(w -> w.contains("limit"));
    }

    @Test
    void acceptsDashedEnumNames() {
        Sample s = new Sample();
        s.loadFromString("mode: slow-start\n");

        assertThat(s.mode).isEqualTo(Mode.SLOW_START);
    }

    @Test
    void doesNotRewriteAnUnchangedFile(@TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Path file = dir.resolve("config.yml");
        new Sample().load(file);
        Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis(1_000L));

        new Sample().load(file);

        assertThat(Files.getLastModifiedTime(file).toMillis()).isEqualTo(1_000L);
    }

    static final class Written extends Config {
        @Path("version") public String version = "1.21";
        @Path("names") public Map<String, List<String>> names = Map.of();
        @Path("toggle") public Toggle toggle = Toggle.ON;
        @Path("limit") public int limit = 5;
        @Path("extra") public Map<String, Object> extra = Map.of();

        @Override
        protected void registerMigrations(MigrationRegistry registry) {
            registry.register(0, 1, ctx -> ctx.set("limit", (Integer) ctx.get("limit") + 1));
        }
    }

    enum Toggle { ON, OFF }

    @Test
    void textFieldsKeepNumbersAsWritten(@TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Path file = dir.resolve("config.yml");
        Files.writeString(file, """
                config-version: 0
                version: 1.20
                names:
                  a: [1e3, +90555]
                toggle: off
                limit: 0x10
                extra:
                  list: [1e3, yes]
                """);

        Written s = new Written();
        s.load(file);

        assertThat(s.version).isEqualTo("1.20");
        assertThat(s.names).containsEntry("a", List.of("1e3", "+90555"));
        assertThat(s.toggle).isEqualTo(Toggle.OFF);
        assertThat(s.limit).isEqualTo(17);
        assertThat(s.extra).containsEntry("list", List.of(1000.0, true));
        assertThat(s.warnings()).isEmpty();
        assertThat(Files.readString(file)).contains("version: \"1.20\"", "- \"1e3\"");
    }
}
