package dev.nixoly.nixlib.database;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RecordTableTest {

    enum Rank { MEMBER, VIP }

    record PlayerStats(UUID playerId, String season, int kills, double balance, boolean banned, Rank rank,
                       Instant lastSeen, Long bestStreak) {
    }

    record NotAllowed(Object value) {
    }

    @TempDir
    Path folder;

    private final List<HikariDatabase> opened = new ArrayList<>();

    @AfterEach
    void closeAll() {
        opened.forEach(HikariDatabase::close);
    }

    @Test
    void roundTripsEveryColumnTypeOnH2AndSqlite() throws Exception {
        for (HikariDatabase db : List.of(h2(), sqlite())) {
            RecordTable<PlayerStats> table = RecordTable.of(db, "player_stats", PlayerStats.class, "playerId", "season");
            table.createAsync().get(5, TimeUnit.SECONDS);
            UUID id = UUID.randomUUID();
            Instant seen = Instant.ofEpochMilli(1_700_000_000_123L);

            table.saveAsync(new PlayerStats(id, "s1", 3, 12.5, false, Rank.MEMBER, seen, null)).get(5, TimeUnit.SECONDS);
            table.saveAsync(new PlayerStats(id, "s1", 9, 40.0, true, Rank.VIP, seen, 7L)).get(5, TimeUnit.SECONDS);
            table.saveAll(List.of(new PlayerStats(id, "s2", 1, 0, false, Rank.MEMBER, seen, null)));

            PlayerStats loaded = table.findAsync(id, "s1").get(5, TimeUnit.SECONDS).orElseThrow();
            assertThat(loaded).isEqualTo(new PlayerStats(id, "s1", 9, 40.0, true, Rank.VIP, seen, 7L));
            assertThat(table.all()).hasSize(2);
            assertThat(table.whereAsync("kills > ?", 5).get(5, TimeUnit.SECONDS)).extracting(PlayerStats::season).containsExactly("s1");
            assertThat(table.find(id, "s2").orElseThrow().bestStreak()).isNull();
            assertThat(table.deleteAsync(id, "s2").get(5, TimeUnit.SECONDS)).isTrue();
            assertThat(table.find(id, "s2")).isEmpty();
        }
    }

    @Test
    void columnsUseSnakeCase() {
        RecordTable<PlayerStats> table = RecordTable.of(h2(), "stats", PlayerStats.class, "playerId");

        assertThat(table.createSql()).contains("player_id CHAR(36) NOT NULL").contains("last_seen BIGINT").contains("PRIMARY KEY (player_id)");
    }

    @Test
    void rejectsWhatItCannotStore() {
        HikariDatabase db = h2();

        assertThatThrownBy(() -> RecordTable.of(db, "x", NotAllowed.class, "value").createSql())
                .hasMessageContaining("unsupported column type");
        assertThatThrownBy(() -> RecordTable.of(db, "x", PlayerStats.class, "nope")).hasMessageContaining("no component nope");
        assertThatThrownBy(() -> RecordTable.of(db, "x", PlayerStats.class, "playerId").find(UUID.randomUUID(), "extra"))
                .hasMessageContaining("1 key columns");
    }

    private HikariDatabase h2() {
        HikariDatabase db = JdbcDatabase.builder(DatabaseType.H2)
                .jdbcUrl("jdbc:h2:mem:records" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1")
                .build();
        opened.add(db);
        return db;
    }

    private HikariDatabase sqlite() {
        HikariDatabase db = new SqliteDatabase(folder.resolve("records.db"));
        opened.add(db);
        return db;
    }
}
