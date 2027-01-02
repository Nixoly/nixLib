package dev.nixoly.nixlib.database;

import com.zaxxer.hikari.HikariConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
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

    record Score(int id, int points) {
    }

    record Note(String id, String body, byte[] image) {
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

    @Test
    void newestOfManyAsyncWritesWins() {
        RecordTable<Score> table = scores(h2());
        List<CompletableFuture<?>> writes = new ArrayList<>();
        for (int id = 0; id < 1000; id++) {
            writes.add(table.saveAsync(new Score(id, 1)));
            writes.add(table.deleteAsync(id));
            writes.add(table.saveAsync(new Score(id, 2)));
            writes.add(table.saveAsync(new Score(-1 - id, 1)));
            writes.add(table.deleteAsync(-1 - id));
        }
        writes.forEach(CompletableFuture::join);

        assertThat(table.all()).hasSize(1000).allMatch(score -> score.id() >= 0 && score.points() == 2);
    }

    @Test
    void queuedWritesDoNotOverwriteALaterSave() throws Exception {
        HikariDatabase db = oneConnection();
        RecordTable<Score> table = scores(db);
        CountDownLatch release = blockWorker(db);

        CompletableFuture<Void> single = table.saveAsync(new Score(1, 1));
        CompletableFuture<Void> batch = table.saveAllAsync(List.of(new Score(1, 2), new Score(2, 2), new Score(2, 3)));
        CompletableFuture<Boolean> delete = table.deleteAsync(1L);
        table.save(new Score(1, 4));
        release.countDown();

        single.get(5, TimeUnit.SECONDS);
        batch.get(5, TimeUnit.SECONDS);
        assertThat(delete.get(5, TimeUnit.SECONDS)).isFalse();
        assertThat(table.all()).containsExactlyInAnyOrder(new Score(1, 4), new Score(2, 3));
        assertThat(table.order.openKeys()).isZero();
    }

    @Test
    void queuedSavesFailWhenTheDatabaseClosesFirst() throws Exception {
        HikariDatabase db = oneConnection();
        RecordTable<Score> table = scores(db);
        blockWorker(db);

        CompletableFuture<Void> save = table.saveAsync(new Score(1, 1));
        CompletableFuture<List<Score>> read = table.whereAsync("points > ?", 0);

        assertThat(db.close(Duration.ofMillis(50))).isFalse();
        assertThat(save).isCompletedExceptionally();
        assertThat(read).isCompletedExceptionally();
        assertThat(table.saveAsync(new Score(1, 1))).isCompletedExceptionally();
        assertThat(table.saveAllAsync(List.of(new Score(1, 1)))).isCompletedExceptionally();
        assertThat(table.deleteAsync(1)).isCompletedExceptionally();
        assertThat(table.whereAsync("points > ?", 0)).isCompletedExceptionally();
    }

    @Test
    void mysqlColumnsTakeMoreThan64Kilobytes() {
        for (String dialect : List.of("mysql", "mariadb")) {
            assertThat(RecordTable.of(h2As(dialect), "notes", Note.class, "id").createSql())
                    .contains("id VARCHAR(191) NOT NULL, body MEDIUMTEXT, image MEDIUMBLOB");
        }
        assertThat(RecordTable.of(h2(), "notes", Note.class, "id").createSql()).contains("body TEXT, image BLOB");
    }

    private static RecordTable<Score> scores(HikariDatabase db) {
        RecordTable<Score> table = RecordTable.of(db, "scores", Score.class, "id");
        table.create();
        return table;
    }

    private static CountDownLatch blockWorker(HikariDatabase db) {
        CountDownLatch release = new CountDownLatch(1);
        db.runAsync(() -> {
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        return release;
    }

    private HikariDatabase oneConnection() {
        HikariDatabase db = JdbcDatabase.builder(DatabaseType.H2)
                .jdbcUrl("jdbc:h2:mem:records" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1")
                .maximumPoolSize(1)
                .build();
        opened.add(db);
        return db;
    }

    private HikariDatabase h2As(String dialect) {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:h2:mem:records" + UUID.randomUUID());
        HikariDatabase db = new HikariDatabase(config) {
            @Override
            public String dialect() {
                return dialect;
            }
        };
        opened.add(db);
        return db;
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
