package dev.nixoly.nixlib.database;

import dev.nixoly.nixlib.utils.ResourceFiles;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;

public final class SchemaMigrator {

    private static final Pattern FILE = Pattern.compile("V(\\d+)__(.+?)(?:\\.([a-z0-9]+))?\\.sql");
    private static final String ANY_DIALECT = "";
    private static final int SLOW_STATEMENT_MILLIS = 600_000;

    private final Database db;
    private final String table;
    private final TreeMap<Integer, Migration> migrations;

    private SchemaMigrator(Builder builder) {
        this.db = builder.db;
        this.table = builder.table;
        this.migrations = new TreeMap<>(builder.migrations);
    }

    public static Builder builder(Database db, String table) {
        Objects.requireNonNull(db, "db");
        DatabaseType.checkTable(table);
        return new Builder(db, table);
    }

    @FunctionalInterface
    public interface Step {

        void run(Connection connection) throws SQLException;
    }

    public record Result(int previousVersion, int currentVersion, List<String> applied, List<String> warnings) {

        public boolean changed() {
            return !applied.isEmpty();
        }
    }

    private Result migrate() {
        Map<Integer, Long> history = openHistory();
        int previous = history.keySet().stream().mapToInt(Integer::intValue).max().orElse(0);
        String dialect = db.dialect();
        List<String> warnings = new ArrayList<>();
        List<String> applied = new ArrayList<>();
        int current = previous;

        for (Map.Entry<Integer, Migration> entry : migrations.entrySet()) {
            int version = entry.getKey();
            Migration migration = entry.getValue();
            Long recorded = history.get(version);
            if (recorded != null) {
                Script script = migration.script(dialect);
                if (script != null && recorded != 0L && recorded != script.checksum()) {
                    warnings.add("V" + version + " (" + migration.description() + ") changed after it was applied");
                }
                current = Math.max(current, version);
                continue;
            }
            if (version < previous) {
                warnings.add("V" + version + " (" + migration.description() + ") is older than schema version "
                        + previous + " and was skipped");
                continue;
            }
            try {
                apply(version, migration, dialect);
                applied.add("V" + version + " " + migration.description());
            } catch (DatabaseException e) {
                history = awaitOtherServer(version, e);
            }
            current = version;
        }
        return new Result(previous, current, List.copyOf(applied), List.copyOf(warnings));
    }

    private Map<Integer, Long> openHistory() {
        try {
            db.execute(createTableSql());
        } catch (DatabaseException e) {
            try {
                return history();
            } catch (DatabaseException unreadable) {
                throw e;
            }
        }
        return history();
    }

    private Map<Integer, Long> history() {
        Map<Integer, Long> history = new HashMap<>();
        for (long[] row : db.queryMany("SELECT version, checksum FROM " + table,
                rs -> new long[]{rs.getInt(1), rs.getLong(2)})) {
            history.put((int) row[0], row[1]);
        }
        return history;
    }

    private Map<Integer, Long> awaitOtherServer(int version, DatabaseException failure) {
        int attempts = Set.of("sqlite", "h2").contains(db.dialect()) ? 1 : 25;
        try {
            for (int i = 0; i < attempts; i++) {
                if (i > 0) {
                    Thread.sleep(200L);
                }
                Map<Integer, Long> history = history();
                if (history.containsKey(version)) {
                    return history;
                }
            }
        } catch (DatabaseException e) {
            failure.addSuppressed(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        throw failure;
    }

    private void apply(int version, Migration migration, String dialect) {
        Script script = migration.step() == null ? migration.script(dialect) : null;
        if (migration.step() == null && script == null) {
            throw new IllegalStateException("V" + version + " has no script for dialect " + dialect);
        }
        long checksum = script == null ? 0L : script.checksum();
        try {
            db.transaction(connection -> {
                withSlowStatements(connection, script == null ? migration.step() : c -> {
                    try (Statement statement = c.createStatement()) {
                        for (String sql : split(script.sql())) {
                            statement.execute(sql);
                        }
                    }
                });
                try (PreparedStatement insert = connection.prepareStatement("INSERT INTO " + table
                        + " (version, description, checksum, applied_at) VALUES (?, ?, ?, ?)")) {
                    insert.setInt(1, version);
                    insert.setString(2, truncate(migration.description()));
                    insert.setLong(3, checksum);
                    insert.setLong(4, System.currentTimeMillis());
                    insert.executeUpdate();
                }
                return null;
            });
        } catch (DatabaseException e) {
            throw new DatabaseException("migration V" + version + " (" + migration.description() + ") failed", e);
        }
    }

    private static int networkTimeout(Connection connection) {
        try {
            return connection.getNetworkTimeout();
        } catch (SQLException | AbstractMethodError unsupported) {
            return 0;
        }
    }

    private static void withSlowStatements(Connection connection, Step work) throws SQLException {
        int timeout = networkTimeout(connection);
        if (timeout <= 0 || timeout >= SLOW_STATEMENT_MILLIS) {
            work.run(connection);
            return;
        }
        connection.setNetworkTimeout(Runnable::run, SLOW_STATEMENT_MILLIS);
        work.run(connection);
        connection.setNetworkTimeout(Runnable::run, timeout);
    }

    private String createTableSql() {
        String columns = "(version INT NOT NULL PRIMARY KEY, description VARCHAR(200) NOT NULL,"
                + " checksum BIGINT NOT NULL, applied_at BIGINT NOT NULL)";
        if ("sqlserver".equals(db.dialect())) {
            return "IF OBJECT_ID(N'" + table + "', N'U') IS NULL CREATE TABLE " + table + " " + columns;
        }
        return "CREATE TABLE IF NOT EXISTS " + table + " " + columns;
    }

    static List<String> split(String sql) {
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int length = sql.length();
        int i = 0;
        while (i < length) {
            char c = sql.charAt(i);
            char next = i + 1 < length ? sql.charAt(i + 1) : '\0';
            if (c == '-' && next == '-') {
                while (i < length && sql.charAt(i) != '\n') {
                    i++;
                }
            } else if (c == '/' && next == '*') {
                int end = sql.indexOf("*/", i + 2);
                i = end < 0 ? length : end + 2;
                current.append(' ');
            } else if (c == '\'' || c == '"' || c == '`') {
                current.append(c);
                i++;
                while (i < length) {
                    char q = sql.charAt(i);
                    current.append(q);
                    i++;
                    if (q == c) {
                        if (i < length && sql.charAt(i) == c) {
                            current.append(c);
                            i++;
                        } else {
                            break;
                        }
                    }
                }
            } else if (c == ';') {
                flush(current, out);
                i++;
            } else {
                current.append(c);
                i++;
            }
        }
        flush(current, out);
        return out;
    }

    private static void flush(StringBuilder current, List<String> out) {
        String statement = current.toString().trim();
        if (!statement.isEmpty()) {
            out.add(statement);
        }
        current.setLength(0);
    }

    private static long checksum(String sql) {
        CRC32 crc = new CRC32();
        crc.update(sql.replace("\r\n", "\n").trim().getBytes(StandardCharsets.UTF_8));
        long value = crc.getValue();
        return value == 0L ? 1L : value;
    }

    private static String truncate(String description) {
        return description.length() <= 200 ? description : description.substring(0, 200);
    }

    private record Script(String sql, long checksum) {
    }

    private record Migration(String description, Map<String, Script> scripts, Step step) {

        Script script(String dialect) {
            Script specific = scripts.get(dialect);
            return specific != null ? specific : scripts.get(ANY_DIALECT);
        }
    }

    public static final class Builder {

        private final Database db;
        private final String table;
        private final Map<Integer, Migration> migrations = new HashMap<>();

        private Builder(Database db, String table) {
            this.db = db;
            this.table = table;
        }

        public Builder resources(Plugin plugin, String folder) {
            return resources(plugin.getClass(), folder);
        }

        public Builder resources(Class<?> anchor, String folder) {
            String base = folder.endsWith("/") ? folder : folder + "/";
            for (String name : ResourceFiles.list(anchor, folder)) {
                Matcher m = FILE.matcher(name);
                if (!m.matches()) {
                    continue;
                }
                int version = version(m.group(1), name);
                String description = m.group(2).replace('_', ' ');
                String dialect = m.group(3) == null ? ANY_DIALECT : m.group(3);
                String sql = read(anchor, base + name);
                Migration existing = migrations.get(version);
                if (existing != null && (existing.step() != null || existing.scripts().containsKey(dialect))) {
                    throw new IllegalStateException("V" + version + " is defined twice (" + name + ")");
                }
                Map<String, Script> scripts = existing == null ? new HashMap<>() : new HashMap<>(existing.scripts());
                scripts.put(dialect, new Script(sql, checksum(sql)));
                String label = existing == null || dialect.equals(ANY_DIALECT) ? description : existing.description();
                migrations.put(version, new Migration(label, scripts, null));
            }
            return this;
        }

        public Builder step(int version, String description, Step step) {
            Objects.requireNonNull(step, "step");
            if (version < 1) {
                throw new IllegalArgumentException("version must be at least 1");
            }
            if (migrations.containsKey(version)) {
                throw new IllegalStateException("V" + version + " is defined twice (" + description + ")");
            }
            migrations.put(version, new Migration(Objects.requireNonNull(description, "description"), Map.of(), step));
            return this;
        }

        public Result run() {
            return new SchemaMigrator(this).migrate();
        }

        public CompletableFuture<Result> runAsync() {
            SchemaMigrator migrator = new SchemaMigrator(this);
            CompletableFuture<Result> result = new CompletableFuture<>();
            db.runAsync(() -> {
                try {
                    result.complete(migrator.migrate());
                } catch (RuntimeException | Error e) {
                    result.completeExceptionally(e);
                }
            }).whenComplete((done, error) -> {
                if (error != null) {
                    result.completeExceptionally(error);
                }
            });
            return result;
        }

        private static int version(String digits, String name) {
            try {
                int version = Integer.parseInt(digits);
                if (version < 1) {
                    throw new IllegalStateException("migration versions start at 1: " + name);
                }
                return version;
            } catch (NumberFormatException e) {
                throw new IllegalStateException("migration version too large: " + name, e);
            }
        }

        private static String read(Class<?> anchor, String path) {
            ClassLoader loader = anchor.getClassLoader();
            try (InputStream in = loader == null ? null : loader.getResourceAsStream(path)) {
                if (in == null) {
                    throw new IllegalStateException("missing resource " + path);
                }
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException("failed to read " + path, e);
            }
        }
    }
}
