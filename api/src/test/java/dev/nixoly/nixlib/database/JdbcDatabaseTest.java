package dev.nixoly.nixlib.database;

import com.zaxxer.hikari.HikariConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JdbcDatabaseTest {

    @TempDir
    Path folder;

    private final List<HikariDatabase> opened = new ArrayList<>();

    @AfterEach
    void closeAll() {
        opened.forEach(HikariDatabase::close);
    }

    @Test
    void poolAndWorkersCarryThePluginChosenName() throws Exception {
        HikariDatabase db = track(JdbcDatabase.builder(DatabaseType.H2)
                .jdbcUrl(memoryUrl())
                .poolName("Homes")
                .build());

        String worker = db.queryOneAsync("SELECT 1", rs -> Thread.currentThread().getName())
                .get(2, TimeUnit.SECONDS).orElseThrow();

        assertThat(db.poolName()).isEqualTo("Homes");
        assertThat(worker).startsWith("Homes-worker-");
    }

    @Test
    void unnamedPoolNeverMentionsTheLibrary() {
        HikariDatabase sqlite = track(new SqliteDatabase(folder.resolve("data.db")));

        assertThat(sqlite.poolName()).isEqualTo("sqlite");
        assertThat(sqlite.poolName().toLowerCase()).doesNotContain("nixlib");
    }

    @Test
    void sqliteConstructorTakesAPoolName() {
        HikariDatabase sqlite = track(new SqliteDatabase(folder.resolve("named.db"), "Warps"));

        assertThat(sqlite.poolName()).isEqualTo("Warps");
        assertThat(sqlite.dialect()).isEqualTo("sqlite");
    }

    @Test
    void sqliteFileInMissingFolderIsCreated() {
        Path file = folder.resolve("plugins").resolve("Homes").resolve("homes.db");
        HikariDatabase db = track(JdbcDatabase.builder(DatabaseType.SQLITE).file(file).build());

        db.execute("CREATE TABLE t (id INTEGER)");

        assertThat(Files.exists(file)).isTrue();
    }

    @Test
    void buildsFromAConfigSection() {
        Map<String, Object> section = Map.of(
                "type", "SQLite",
                "file", "stats.db",
                "pool-name", "Stats",
                "pool", Map.of("maximum-size", 8, "connection-timeout-ms", "4000"));

        JdbcDatabase db = track(JdbcDatabase.fromConfig(section, folder).build());

        assertThat(db.type()).isEqualTo(DatabaseType.SQLITE);
        assertThat(db.poolName()).isEqualTo("Stats");
        assertThat(Files.exists(folder.resolve("stats.db"))).isTrue();
    }

    @Test
    void configWithoutTypeIsRejected() {
        assertThatThrownBy(() -> JdbcDatabase.fromConfig(Map.of("file", "x.db"), folder))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("type");
    }

    @Test
    void malformedPoolNumberNamesTheKey() {
        Map<String, Object> section = Map.of("type", "h2", "pool", Map.of("maximum-size", "lots"));

        assertThatThrownBy(() -> JdbcDatabase.fromConfig(section, folder))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maximum-size");
    }

    @Test
    void missingDriverExplainsWhatToAdd() {
        JdbcDatabase.Builder builder = JdbcDatabase.builder(DatabaseType.POSTGRESQL).database("mc");

        assertThatThrownBy(builder::build)
                .isInstanceOf(DatabaseException.class)
                .hasMessageContaining("org.postgresql.Driver")
                .hasMessageContaining("org.postgresql:postgresql");
    }

    @Test
    void unreachableDatabaseThrowsADatabaseException() {
        JdbcDatabase.Builder builder = JdbcDatabase.builder(DatabaseType.H2)
                .jdbcUrl("jdbc:h2:tcp://127.0.0.1:1/mc")
                .connectionTimeout(Duration.ofMillis(250));

        assertThatThrownBy(builder::build).isInstanceOf(DatabaseException.class).hasMessageContaining("cannot open the h2 database");
    }

    @Test
    void sqliteConnectionsAreKeptUnlessALifetimeIsSet() {
        assertThat(JdbcDatabase.builder(DatabaseType.SQLITE).file(folder.resolve("a.db")).hikariConfig().getMaxLifetime()).isZero();
        assertThat(JdbcDatabase.builder(DatabaseType.SQLITE).file(folder.resolve("a.db")).maxLifetime(Duration.ofMinutes(5))
                .hikariConfig().getMaxLifetime()).isEqualTo(300_000L);
        assertThat(JdbcDatabase.builder(DatabaseType.H2).jdbcUrl(memoryUrl()).hikariConfig().getMaxLifetime()).isPositive();
    }

    @Test
    void closeReportsDroppedTasks() {
        List<String> logged = new CopyOnWriteArrayList<>();
        Logger logger = Logger.getLogger("nixLib");
        logger.setFilter(record -> !logged.add(record.getMessage()));
        try {
            HikariDatabase db = track(JdbcDatabase.builder(DatabaseType.H2).jdbcUrl(memoryUrl()).poolName("Homes").maximumPoolSize(1).build());
            CountDownLatch never = new CountDownLatch(1);
            db.transactionAsync(c -> {
                try {
                    return never.await(1, TimeUnit.MINUTES);
                } catch (InterruptedException e) {
                    return false;
                }
            });
            db.updateAsync("UPDATE homes SET world = 'a'");
            db.updateAsync("UPDATE homes SET world = 'b'");

            db.close(Duration.ofMillis(50));
        } finally {
            logger.setFilter(null);
        }

        assertThat(logged).containsExactly("[Homes] queries still running after 50 ms; 2 queued tasks dropped");
    }

    @Test
    void transactionIsNotReportedAsFailedAfterItsCommit() {
        for (String state : new String[]{null, "08006"}) {
            HikariDatabase db = losingConnectionsAfterCommit(state);
            db.execute("CREATE TABLE accounts (id VARCHAR(8) PRIMARY KEY, balance INT)");
            db.execute("INSERT INTO accounts VALUES ('a', 100)");

            int rows = db.transaction(c -> c.createStatement().executeUpdate("UPDATE accounts SET balance = 70"));
            db.update("UPDATE accounts SET balance = balance - 1");

            assertThat(rows).isEqualTo(1);
            assertThat(balance(db, "a")).isEqualTo(69);
        }
    }

    private HikariDatabase losingConnectionsAfterCommit(String state) {
        String url = memoryUrl();
        HikariConfig config = new HikariConfig();
        config.setMaximumPoolSize(1);
        config.setDataSource(intercept(DataSource.class, null, (method, args) -> {
            if (!method.equals("getConnection")) {
                return 0;
            }
            AtomicBoolean committed = new AtomicBoolean();
            return intercept(Connection.class, DriverManager.getConnection(url), (call, values) -> {
                committed.compareAndSet(false, call.equals("commit"));
                if (committed.get() && call.equals("setAutoCommit")) {
                    throw new SQLException("connection reset", state);
                }
                return null;
            });
        }));
        return track(new HikariDatabase(config, DatabaseType.H2) {
            @Override
            public String dialect() {
                return "h2";
            }
        });
    }

    private interface Interceptor {

        Object call(String method, Object[] args) throws SQLException;
    }

    private static <T> T intercept(Class<T> type, T real, Interceptor interceptor) {
        return type.cast(Proxy.newProxyInstance(JdbcDatabaseTest.class.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            Object answer = interceptor.call(method.getName(), args);
            if (answer != null || real == null) {
                return answer;
            }
            try {
                return method.invoke(real, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }));
    }

    @Test
    void transactionCommitsWhenCallbackReturns() {
        HikariDatabase db = h2WithAccounts();

        db.transaction(c -> {
            transfer(c, "a", "b", 30);
            return null;
        });

        assertThat(balance(db, "a")).isEqualTo(70);
        assertThat(balance(db, "b")).isEqualTo(30);
    }

    @Test
    void rollsBackWhenCallbackThrows() {
        HikariDatabase db = h2WithAccounts();

        assertThatThrownBy(() -> db.transaction(c -> {
            transfer(c, "a", "b", 30);
            throw new IllegalStateException("insufficient funds");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(balance(db, "a")).isEqualTo(100);
        assertThat(balance(db, "b")).isZero();
    }

    @Test
    void sqliteKeepsWorkingAfterAFullDisk() {
        HikariDatabase db = track(new SqliteDatabase(folder.resolve("full.db")));
        db.execute("CREATE TABLE notes (body TEXT)");
        long pages = db.queryOne("PRAGMA page_count", rs -> rs.getLong(1)).orElseThrow();
        db.queryOne("PRAGMA max_page_count = " + (pages + 1), rs -> rs.getLong(1));

        assertThatThrownBy(() -> db.batch("INSERT INTO notes VALUES (?)", notes("x".repeat(20_000))))
                .hasStackTraceContaining("SQLITE_FULL");
        db.batch("INSERT INTO notes VALUES (?)", notes("first"));
        db.batch("INSERT INTO notes VALUES (?)", notes("second"));

        assertThat(db.queryMany("SELECT body FROM notes", rs -> rs.getString(1))).containsExactly("first", "second");
    }

    @Test
    void sqliteKeepsWorkingAfterATransactionThatCouldNotStart() throws SQLException {
        Path file = folder.resolve("busy.db");
        HikariDatabase db = track(JdbcDatabase.builder(DatabaseType.SQLITE).file(file)
                .property("transaction_mode", "IMMEDIATE")
                .property("busy_timeout", "0")
                .build());
        db.execute("CREATE TABLE notes (body TEXT)");

        try (Connection other = DriverManager.getConnection("jdbc:sqlite:" + file);
             Statement lock = other.createStatement()) {
            lock.execute("BEGIN IMMEDIATE");
            assertThatThrownBy(() -> db.batch("INSERT INTO notes VALUES (?)", notes("blocked")))
                    .isInstanceOf(DatabaseException.class);
            lock.execute("COMMIT");
        }
        db.batch("INSERT INTO notes VALUES (?)", notes("first"));

        assertThat(db.queryMany("SELECT body FROM notes", rs -> rs.getString(1))).containsExactly("first");
    }

    private static List<Object[]> notes(String body) {
        return List.<Object[]>of(new Object[]{body});
    }

    @Test
    void sqlFailureInsideTransactionBecomesDatabaseException() {
        HikariDatabase db = h2WithAccounts();

        assertThatThrownBy(() -> db.transaction(c -> {
            transfer(c, "a", "b", 30);
            try (PreparedStatement ps = c.prepareStatement("UPDATE missing_table SET x = 1")) {
                return ps.executeUpdate();
            }
        })).isInstanceOf(DatabaseException.class);

        assertThat(balance(db, "a")).isEqualTo(100);
    }

    @Test
    void batchAppliesEveryRow() {
        HikariDatabase db = h2WithAccounts();

        int[] counts = db.batch("INSERT INTO accounts (id, balance) VALUES (?, ?)", List.of(
                new Object[]{"c", 1}, new Object[]{"d", 2}, new Object[]{"e", 3}));

        assertThat(counts).hasSize(3);
        assertThat(db.queryOne("SELECT COUNT(*) FROM accounts", rs -> rs.getInt(1))).contains(5);
    }

    @Test
    void failedBatchLeavesNoRowsBehind() {
        HikariDatabase db = h2WithAccounts();

        assertThatThrownBy(() -> db.batch("INSERT INTO accounts (id, balance) VALUES (?, ?)", List.of(
                new Object[]{"c", 1}, new Object[]{"a", 2})))
                .isInstanceOf(DatabaseException.class);

        assertThat(db.queryOne("SELECT COUNT(*) FROM accounts", rs -> rs.getInt(1))).contains(2);
    }

    @Test
    void insertReturnsGeneratedKey() throws Exception {
        HikariDatabase db = track(JdbcDatabase.builder(DatabaseType.H2).jdbcUrl(memoryUrl()).build());
        db.execute("CREATE TABLE notes (id BIGINT AUTO_INCREMENT PRIMARY KEY, body VARCHAR(64))");

        long first = db.insert("INSERT INTO notes (body) VALUES (?)", "hello");
        long second = db.insertAsync("INSERT INTO notes (body) VALUES (?)", "again").get(2, TimeUnit.SECONDS);

        assertThat(first).isEqualTo(1L);
        assertThat(second).isEqualTo(2L);
    }

    @Test
    void ignoredSqliteInsertHasNoGeneratedKey() {
        HikariDatabase db = track(new SqliteDatabase(folder.resolve("names.db")));
        db.execute("CREATE TABLE names (id INTEGER PRIMARY KEY, name TEXT UNIQUE)");

        assertThat(db.insert("INSERT OR IGNORE INTO names (name) VALUES (?)", "steve")).isEqualTo(1L);
        assertThat(db.insert("INSERT OR IGNORE INTO names (name) VALUES (?)", "alex")).isEqualTo(2L);
        assertThat(db.insert("INSERT OR IGNORE INTO names (name) VALUES (?)", "steve")).isEqualTo(-1L);
    }

    @Test
    void sqliteUpsertOverwritesExistingRow() {
        HikariDatabase db = track(JdbcDatabase.builder(DatabaseType.SQLITE).file(folder.resolve("up.db")).build());
        db.execute("CREATE TABLE stats (uuid TEXT PRIMARY KEY, kills INTEGER, deaths INTEGER)");
        List<String> columns = List.of("uuid", "kills", "deaths");

        db.upsert("stats", List.of("uuid"), columns, "p1", 1, 0);
        db.upsert("stats", List.of("uuid"), columns, "p1", 5, 2);

        assertThat(db.queryOne("SELECT kills FROM stats WHERE uuid = ?", rs -> rs.getInt(1), "p1")).contains(5);
        assertThat(db.queryOne("SELECT COUNT(*) FROM stats", rs -> rs.getInt(1))).contains(1);
    }

    @Test
    void h2UpsertOverwritesExistingRow() {
        HikariDatabase db = track(JdbcDatabase.builder(DatabaseType.H2).jdbcUrl(memoryUrl()).build());
        db.execute("CREATE TABLE homes (owner VARCHAR(36), name VARCHAR(16), world VARCHAR(32), PRIMARY KEY (owner, name))");
        List<String> columns = List.of("owner", "name", "world");

        db.upsert("homes", List.of("owner", "name"), columns, "p1", "base", "world");
        db.upsert("homes", List.of("owner", "name"), columns, "p1", "base", "nether");

        assertThat(db.queryOne("SELECT world FROM homes WHERE owner = ? AND name = ?",
                rs -> rs.getString(1), "p1", "base")).contains("nether");
    }

    @Test
    void upsertRejectsValueCountMismatch() {
        HikariDatabase db = track(JdbcDatabase.builder(DatabaseType.H2).jdbcUrl(memoryUrl()).build());

        assertThatThrownBy(() -> db.upsert("t", List.of("a"), List.of("a", "b"), "only-one"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void updateAsyncReportsAffectedRows() throws Exception {
        HikariDatabase db = h2WithAccounts();

        int rows = db.updateAsync("UPDATE accounts SET balance = balance + 1").get(2, TimeUnit.SECONDS);

        assertThat(rows).isEqualTo(2);
    }

    private HikariDatabase h2WithAccounts() {
        HikariDatabase db = track(JdbcDatabase.builder(DatabaseType.H2).jdbcUrl(memoryUrl()).build());
        db.execute("CREATE TABLE accounts (id VARCHAR(8) PRIMARY KEY, balance INT)");
        db.execute("INSERT INTO accounts VALUES ('a', 100), ('b', 0)");
        return db;
    }

    private static void transfer(Connection c, String from, String to, int amount) throws SQLException {
        try (PreparedStatement debit = c.prepareStatement("UPDATE accounts SET balance = balance - ? WHERE id = ?");
             PreparedStatement credit = c.prepareStatement("UPDATE accounts SET balance = balance + ? WHERE id = ?")) {
            debit.setInt(1, amount);
            debit.setString(2, from);
            debit.executeUpdate();
            credit.setInt(1, amount);
            credit.setString(2, to);
            credit.executeUpdate();
        }
    }

    private static int balance(HikariDatabase db, String id) {
        return db.queryOne("SELECT balance FROM accounts WHERE id = ?", rs -> rs.getInt(1), id).orElseThrow();
    }

    private static String memoryUrl() {
        return "jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
    }

    private <T extends HikariDatabase> T track(T db) {
        opened.add(db);
        return db;
    }

    @Test
    void slowQueriesAreLoggedPastTheThreshold() {
        java.util.logging.Logger logger = java.util.logging.Logger.getLogger("nixLib");
        List<String> logged = new java.util.concurrent.CopyOnWriteArrayList<>();
        java.util.logging.Handler handler = new java.util.logging.Handler() {
            @Override
            public void publish(java.util.logging.LogRecord record) {
                logged.add(record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        logger.addHandler(handler);
        try {
            HikariDatabase db = track(JdbcDatabase.builder(DatabaseType.H2)
                    .jdbcUrl(memoryUrl())
                    .poolName("Slow")
                    .slowQueryThreshold(java.time.Duration.ofNanos(1))
                    .build());
            db.queryOne("SELECT 1", rs -> rs.getInt(1));
            db.slowQueryThreshold(null);
            db.queryOne("SELECT 2", rs -> rs.getInt(1));
        } finally {
            logger.removeHandler(handler);
        }

        assertThat(logged).anyMatch(line -> line.contains("slow query") && line.contains("SELECT 1"));
        assertThat(logged).noneMatch(line -> line.contains("SELECT 2"));
    }
}
