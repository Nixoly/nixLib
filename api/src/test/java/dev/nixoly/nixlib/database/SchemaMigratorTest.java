package dev.nixoly.nixlib.database;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.PreparedStatement;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SchemaMigratorTest {

    private JdbcDatabase db;

    @BeforeEach
    void open() {
        db = JdbcDatabase.builder(DatabaseType.H2)
                .jdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1")
                .poolName("Migrations")
                .build();
    }

    @AfterEach
    void close() {
        db.close();
    }

    private SchemaMigrator.Builder migrator() {
        return SchemaMigrator.builder(db, "homes_schema").resources(SchemaMigratorTest.class, "db/migrations");
    }

    @Test
    void appliesPendingInOrder() {
        SchemaMigrator.Result result = migrator().run();

        assertThat(result.previousVersion()).isZero();
        assertThat(result.currentVersion()).isEqualTo(3);
        assertThat(result.applied()).containsExactly("V1 create homes", "V2 add world", "V3 only postgres");
        assertThat(result.warnings()).isEmpty();
        assertThat(db.queryMany("SELECT name FROM homes ORDER BY name", rs -> rs.getString(1)))
                .containsExactly("a;b", "it's");
    }

    @Test
    void prefersDialectFile() {
        migrator().run();

        assertThat(db.queryOne("SELECT world FROM homes WHERE name = 'a;b'", rs -> rs.getString(1)))
                .contains("world");
        assertThatThrownBy(() -> db.queryOne("SELECT world_generic FROM homes", rs -> rs.getString(1)))
                .isInstanceOf(DatabaseException.class);
    }

    @Test
    void skipsAppliedVersions() {
        migrator().run();
        SchemaMigrator.Result again = migrator().run();

        assertThat(again.changed()).isFalse();
        assertThat(again.previousVersion()).isEqualTo(3);
        assertThat(again.currentVersion()).isEqualTo(3);
        assertThat(db.queryOne("SELECT COUNT(*) FROM homes_schema", rs -> rs.getInt(1))).contains(3);
    }

    @Test
    void warnsOnChangedChecksum() {
        migrator().run();
        db.update("UPDATE homes_schema SET checksum = 42 WHERE version = 1");

        SchemaMigrator.Result result = migrator().run();

        assertThat(result.warnings()).containsExactly("V1 (create homes) changed after it was applied");
    }

    @Test
    void javaStepsRunAfterScripts() {
        SchemaMigrator.Result result = migrator()
                .step(4, "seed spawn", connection -> {
                    try (PreparedStatement ps = connection.prepareStatement("INSERT INTO homes (owner, name) VALUES (?, ?)")) {
                        ps.setString(1, "server");
                        ps.setString(2, "spawn");
                        ps.executeUpdate();
                    }
                })
                .run();

        assertThat(result.applied()).endsWith("V4 seed spawn");
        assertThat(db.queryOne("SELECT owner FROM homes WHERE name = 'spawn'", rs -> rs.getString(1))).contains("server");
    }

    @Test
    void olderPendingVersionIsSkippedWithWarning() {
        migrator().step(6, "six", connection -> {}).run();

        SchemaMigrator.Result result = migrator()
                .step(5, "five", connection -> {})
                .step(6, "six", connection -> {})
                .run();

        assertThat(result.applied()).isEmpty();
        assertThat(result.warnings()).containsExactly("V5 (five) is older than schema version 6 and was skipped");
    }

    @Test
    void failedMigrationRollsBackAndStops() {
        assertThatThrownBy(() -> migrator().step(4, "broken", connection -> {
            connection.createStatement().execute("INSERT INTO homes (owner, name) VALUES ('x', 'y')");
            connection.createStatement().execute("INSERT INTO nowhere VALUES (1)");
        }).run()).isInstanceOf(DatabaseException.class).hasMessageContaining("V4 (broken)");

        assertThat(db.queryOne("SELECT COUNT(*) FROM homes WHERE owner = 'x'", rs -> rs.getInt(1))).contains(0);
        assertThat(db.queryOne("SELECT MAX(version) FROM homes_schema", rs -> rs.getInt(1))).contains(3);
    }

    @Test
    void duplicateVersionFails() {
        assertThatThrownBy(() -> migrator().step(1, "again", connection -> {}))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> SchemaMigrator.builder(db, "bad name"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void splitsStatementsOutsideQuotesAndComments() {
        List<String> parts = SchemaMigrator.split("""
                -- comment; with semicolon
                CREATE TABLE t (a TEXT); /* block; comment */
                INSERT INTO t VALUES ('x;y'); INSERT INTO t VALUES ("q;");
                """);

        assertThat(parts).containsExactly("CREATE TABLE t (a TEXT)", "INSERT INTO t VALUES ('x;y')",
                "INSERT INTO t VALUES (\"q;\")");
    }
}
