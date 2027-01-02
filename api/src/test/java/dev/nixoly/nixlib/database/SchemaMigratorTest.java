package dev.nixoly.nixlib.database;

import com.zaxxer.hikari.HikariConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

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
    void acceptsAMigrationThatAnotherServerFinishes() throws Exception {
        String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
        try (HikariDatabase first = new MysqlLike(url); HikariDatabase second = new MysqlLike(url)) {
            CountDownLatch created = new CountDownLatch(1);
            CompletableFuture<SchemaMigrator.Result> slow = SchemaMigrator.builder(first, "shop_schema")
                    .step(1, "shops", connection -> {
                        connection.createStatement().execute("CREATE TABLE shops (id INT PRIMARY KEY)");
                        created.countDown();
                        pause(600L);
                    })
                    .runAsync();
            created.await(5, TimeUnit.SECONDS);

            SchemaMigrator.Result result = SchemaMigrator.builder(second, "shop_schema")
                    .step(1, "shops", connection -> connection.createStatement().execute("CREATE TABLE shops (id INT PRIMARY KEY)"))
                    .step(2, "owners", connection -> connection.createStatement().execute("ALTER TABLE shops ADD COLUMN owner INT"))
                    .run();

            assertThat(slow.get(5, TimeUnit.SECONDS).applied()).containsExactly("V1 shops");
            assertThat(result.applied()).containsExactly("V2 owners");
            assertThat(result.currentVersion()).isEqualTo(2);
        }
    }

    @Test
    void continuesWhereAFasterServerStopped() {
        String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
        try (HikariDatabase fast = new MysqlLike(url); HikariDatabase slow = new MysqlLike(url)) {
            SchemaMigrator.Builder faster = SchemaMigrator.builder(fast, "shop_schema")
                    .step(1, "shops", connection -> connection.createStatement().execute("CREATE TABLE shops (id INT PRIMARY KEY)"))
                    .step(2, "owners", connection -> connection.createStatement().execute("ALTER TABLE shops ADD COLUMN owner INT"));

            SchemaMigrator.Result result = SchemaMigrator.builder(slow, "shop_schema")
                    .step(1, "shops", connection -> {
                        faster.run();
                        connection.createStatement().execute("CREATE TABLE shops (id INT PRIMARY KEY)");
                    })
                    .step(2, "owners", connection -> {
                        throw new IllegalStateException("already applied");
                    })
                    .run();

            assertThat(result.applied()).isEmpty();
            assertThat(result.currentVersion()).isEqualTo(2);
        }
    }

    @Test
    void historyTableMayAppearWhileItIsCreated() {
        String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
        try (HikariDatabase late = new MysqlLike(url) {
            @Override
            public void execute(String sql, Object... params) {
                super.execute(sql, params);
                throw new DatabaseException("execute failed", new SQLException("duplicate key value"));
            }
        }) {
            assertThat(SchemaMigrator.builder(late, "shop_schema").step(1, "one", connection -> { }).run().currentVersion()).isEqualTo(1);
        }
    }

    @Test
    void runAsyncFailsOnAClosedDatabase() {
        db.close();

        assertThat(migrator().runAsync()).isCompletedExceptionally();
    }

    @Test
    void migrationsMayRunLongerThanTheNetworkTimeout() {
        AtomicInteger timeout = new AtomicInteger(30_000);
        List<Integer> during = new ArrayList<>();
        try (HikariDatabase slow = new MysqlLike("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1") {
            @Override
            public Connection borrow() throws SQLException {
                return withNetworkTimeout(super.borrow(), timeout);
            }
        }) {
            SchemaMigrator.builder(slow, "shop_schema").step(1, "one", connection -> during.add(connection.getNetworkTimeout())).run();
            assertThat(during).containsExactly(600_000);
            assertThat(timeout).hasValue(30_000);

            timeout.set(-1);
            SchemaMigrator.builder(slow, "shop_schema").step(2, "two", connection -> during.add(timeout.get())).run();
            assertThat(during).containsExactly(600_000, -1);
        }
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static Connection withNetworkTimeout(Connection real, AtomicInteger timeout) {
        return (Connection) Proxy.newProxyInstance(SchemaMigratorTest.class.getClassLoader(), new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    if (method.getName().endsWith("NetworkTimeout") && timeout.get() < 0) {
                        throw new AbstractMethodError("old driver");
                    }
                    if (method.getName().equals("getNetworkTimeout")) {
                        return timeout.get();
                    }
                    if (method.getName().equals("setNetworkTimeout")) {
                        timeout.set((int) args[1]);
                        return null;
                    }
                    try {
                        return method.invoke(real, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    private static class MysqlLike extends HikariDatabase {

        MysqlLike(String url) {
            super(config(url));
        }

        private static HikariConfig config(String url) {
            HikariConfig config = new HikariConfig();
            config.setJdbcUrl(url);
            return config;
        }

        @Override
        public String dialect() {
            return "mysql";
        }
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
