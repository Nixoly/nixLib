package dev.nixoly.nixlib.database;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.ToIntFunction;

public final class RecordTable<R extends Record> {

    private final Database db;
    private final DatabaseType dialect;
    private final String table;
    private final Class<R> type;
    private final Column[] columns;
    private final List<String> keys;
    private final Constructor<R> constructor;
    private final String upsert;
    private final String selectAll;
    private final String keyFilter;
    final WriteOrder order = new WriteOrder();

    private RecordTable(Database db, String table, Class<R> type, List<String> keyComponents) {
        if (!type.isRecord()) {
            throw new IllegalArgumentException(type.getName() + " is not a record");
        }
        this.db = db;
        this.dialect = DatabaseType.parse(db.dialect());
        this.table = table;
        this.type = type;
        RecordComponent[] components = type.getRecordComponents();
        this.columns = new Column[components.length];
        Class<?>[] parameterTypes = new Class<?>[components.length];
        for (int i = 0; i < components.length; i++) {
            Method accessor = components[i].getAccessor();
            accessor.setAccessible(true);
            columns[i] = new Column(components[i].getName(), snake(components[i].getName()), components[i].getType(), accessor);
            parameterTypes[i] = components[i].getType();
        }
        List<String> keyColumns = new ArrayList<>(keyComponents.size());
        for (String key : keyComponents) {
            Column column = column(key);
            keyColumns.add(column.sql);
        }
        if (keyColumns.isEmpty()) {
            throw new IllegalArgumentException("a record table needs at least one key component");
        }
        this.keys = List.copyOf(keyColumns);
        try {
            this.constructor = type.getDeclaredConstructor(parameterTypes);
            constructor.setAccessible(true);
        } catch (NoSuchMethodException e) {
            throw new IllegalArgumentException("no canonical constructor on " + type.getName(), e);
        }
        List<String> names = Arrays.stream(columns).map(Column::sql).toList();
        this.upsert = dialect.upsert(table, keys, names);
        this.selectAll = "SELECT " + String.join(", ", names) + " FROM " + table;
        this.keyFilter = String.join(" AND ", keys.stream().map(k -> k + " = ?").toList());
    }

    public static <R extends Record> RecordTable<R> of(Database db, String table, Class<R> type, String... keyComponents) {
        return new RecordTable<>(Objects.requireNonNull(db, "db"), table, type, List.of(keyComponents));
    }

    public String createSql() {
        StringBuilder sql = new StringBuilder("CREATE TABLE IF NOT EXISTS ").append(table).append(" (");
        for (Column column : columns) {
            sql.append(column.sql).append(' ').append(sqlType(column.type, keys.contains(column.sql)));
            if (column.type.isPrimitive() || keys.contains(column.sql)) {
                sql.append(" NOT NULL");
            }
            sql.append(", ");
        }
        sql.append("PRIMARY KEY (").append(String.join(", ", keys)).append("))");
        if (dialect == DatabaseType.SQL_SERVER) {
            return "IF OBJECT_ID(N'" + table + "', N'U') IS NULL " + sql.toString().replace("CREATE TABLE IF NOT EXISTS", "CREATE TABLE");
        }
        return sql.toString();
    }

    public void create() {
        db.execute(createSql());
    }

    public CompletableFuture<Void> createAsync() {
        return db.executeAsync(createSql());
    }

    public void save(R record) {
        Object[] values = values(record);
        write(List.of(keyOf(record)), key -> db.update(upsert, values));
    }

    public CompletableFuture<Void> saveAsync(R record) {
        Object[] values = values(record);
        return writeAsync(List.of(keyOf(record)), key -> db.update(upsert, values)).thenAccept(rows -> { });
    }

    public void saveAll(List<R> records) {
        Map<List<String>, R> byKey = byKey(records);
        write(byKey.keySet(), keys -> saveAll(byKey, keys));
    }

    public CompletableFuture<Void> saveAllAsync(List<R> records) {
        Map<List<String>, R> byKey = byKey(records);
        return writeAsync(byKey.keySet(), keys -> saveAll(byKey, keys)).thenAccept(rows -> { });
    }

    public Optional<R> find(Object... key) {
        return db.queryOne(selectAll + " WHERE " + keyFilter, this::read, keyValues(key));
    }

    public CompletableFuture<Optional<R>> findAsync(Object... key) {
        return db.queryOneAsync(selectAll + " WHERE " + keyFilter, this::read, keyValues(key));
    }

    public List<R> all() {
        return db.queryMany(selectAll, this::read);
    }

    public List<R> where(String condition, Object... params) {
        return db.queryMany(selectAll + " WHERE " + condition, this::read, convertAll(params));
    }

    public CompletableFuture<List<R>> whereAsync(String condition, Object... params) {
        return db.queryManyAsync(selectAll + " WHERE " + condition, this::read, convertAll(params));
    }

    public boolean delete(Object... key) {
        Object[] values = keyValues(key);
        return write(List.of(texts(values)), row -> db.update("DELETE FROM " + table + " WHERE " + keyFilter, values)) > 0;
    }

    public CompletableFuture<Boolean> deleteAsync(Object... key) {
        Object[] values = keyValues(key);
        return writeAsync(List.of(texts(values)), row -> db.update("DELETE FROM " + table + " WHERE " + keyFilter, values))
                .thenApply(rows -> rows > 0);
    }

    public String table() {
        return table;
    }

    private int write(Collection<List<String>> keys, ToIntFunction<List<List<String>>> write) {
        try (WriteOrder.Ticket ticket = order.ticket(keys)) {
            return ticket.write(write);
        }
    }

    private CompletableFuture<Integer> writeAsync(Collection<List<String>> keys, ToIntFunction<List<List<String>>> write) {
        WriteOrder.Ticket ticket = order.ticket(keys);
        AtomicInteger rows = new AtomicInteger();
        return db.runAsync(() -> rows.set(ticket.write(write)))
                .whenComplete((done, error) -> ticket.close())
                .thenApply(done -> rows.get());
    }

    private int saveAll(Map<List<String>, R> byKey, List<List<String>> keys) {
        return db.batch(upsert, keys.stream().map(key -> values(byKey.get(key))).toList()).length;
    }

    private Map<List<String>, R> byKey(List<R> records) {
        Map<List<String>, R> byKey = new LinkedHashMap<>();
        for (R record : records) {
            byKey.put(keyOf(record), record);
        }
        return byKey;
    }

    private List<String> keyOf(R record) {
        return texts(keys.stream().map(key -> value(column(key), record)).toArray());
    }

    private static List<String> texts(Object[] key) {
        return Arrays.stream(key).map(String::valueOf).toList();
    }

    private Column column(String component) {
        for (Column column : columns) {
            if (column.name.equals(component) || column.sql.equals(component)) {
                return column;
            }
        }
        throw new IllegalArgumentException(type.getSimpleName() + " has no component " + component);
    }

    private Object[] values(R record) {
        Object[] values = new Object[columns.length];
        for (int i = 0; i < columns.length; i++) {
            values[i] = value(columns[i], record);
        }
        return values;
    }

    private Object value(Column column, R record) {
        try {
            return toSql(column.accessor.invoke(record));
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new IllegalStateException("cannot read " + column.name + " of " + type.getSimpleName(), e);
        }
    }

    private Object[] keyValues(Object[] key) {
        if (key.length != keys.size()) {
            throw new IllegalArgumentException(table + " has " + keys.size() + " key columns, got " + key.length + " values");
        }
        return convertAll(key);
    }

    private static Object[] convertAll(Object[] params) {
        Object[] out = new Object[params.length];
        for (int i = 0; i < params.length; i++) {
            out[i] = toSql(params[i]);
        }
        return out;
    }

    private R read(ResultSet row) throws SQLException {
        Object[] args = new Object[columns.length];
        for (int i = 0; i < columns.length; i++) {
            args[i] = fromSql(row, i + 1, columns[i].type);
        }
        try {
            return constructor.newInstance(args);
        } catch (InstantiationException | IllegalAccessException | InvocationTargetException e) {
            throw new IllegalStateException("cannot build " + type.getSimpleName() + " from row", e);
        }
    }

    private static Object toSql(Object value) {
        if (value instanceof UUID uuid) {
            return uuid.toString();
        }
        if (value instanceof Instant instant) {
            return instant.toEpochMilli();
        }
        if (value instanceof Enum<?> constant) {
            return constant.name();
        }
        return value;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object fromSql(ResultSet row, int index, Class<?> type) throws SQLException {
        if (type == int.class || type == Integer.class) {
            int v = row.getInt(index);
            return row.wasNull() && type == Integer.class ? null : v;
        }
        if (type == long.class || type == Long.class) {
            long v = row.getLong(index);
            return row.wasNull() && type == Long.class ? null : v;
        }
        if (type == double.class || type == Double.class) {
            double v = row.getDouble(index);
            return row.wasNull() && type == Double.class ? null : v;
        }
        if (type == float.class || type == Float.class) {
            float v = row.getFloat(index);
            return row.wasNull() && type == Float.class ? null : v;
        }
        if (type == boolean.class || type == Boolean.class) {
            boolean v = row.getBoolean(index);
            return row.wasNull() && type == Boolean.class ? null : v;
        }
        if (type == String.class) {
            return row.getString(index);
        }
        if (type == UUID.class) {
            String text = row.getString(index);
            return text == null ? null : UUID.fromString(text.trim());
        }
        if (type == Instant.class) {
            long millis = row.getLong(index);
            return row.wasNull() ? null : Instant.ofEpochMilli(millis);
        }
        if (type.isEnum()) {
            String text = row.getString(index);
            return text == null ? null : Enum.valueOf((Class) type, text);
        }
        if (type == byte[].class) {
            return row.getBytes(index);
        }
        throw new IllegalArgumentException("unsupported column type " + type.getName());
    }

    private String sqlType(Class<?> type, boolean key) {
        if (type == int.class || type == Integer.class) {
            return "INT";
        }
        if (type == long.class || type == Long.class || type == Instant.class) {
            return "BIGINT";
        }
        if (type == double.class || type == Double.class || type == float.class || type == Float.class) {
            return dialect == DatabaseType.SQL_SERVER ? "FLOAT" : "DOUBLE PRECISION";
        }
        if (type == boolean.class || type == Boolean.class) {
            return dialect == DatabaseType.SQL_SERVER ? "BIT" : "BOOLEAN";
        }
        if (type == UUID.class) {
            return "CHAR(36)";
        }
        if (type.isEnum()) {
            return "VARCHAR(64)";
        }
        if (type == String.class) {
            if (key) {
                return "VARCHAR(191)";
            }
            return switch (dialect) {
                case MYSQL, MARIADB -> "MEDIUMTEXT";
                case SQL_SERVER -> "NVARCHAR(MAX)";
                default -> "TEXT";
            };
        }
        if (type == byte[].class) {
            return switch (dialect) {
                case MYSQL, MARIADB -> "MEDIUMBLOB";
                case POSTGRESQL -> "BYTEA";
                case SQL_SERVER -> "VARBINARY(MAX)";
                default -> "BLOB";
            };
        }
        throw new IllegalArgumentException("unsupported column type " + type.getName());
    }

    static String snake(String camel) {
        StringBuilder out = new StringBuilder(camel.length() + 4);
        for (int i = 0; i < camel.length(); i++) {
            char c = camel.charAt(i);
            if (Character.isUpperCase(c)) {
                if (i > 0) {
                    out.append('_');
                }
                out.append(Character.toLowerCase(c));
            } else {
                out.append(c);
            }
        }
        return out.toString().toLowerCase(Locale.ROOT);
    }

    private record Column(String name, String sql, Class<?> type, Method accessor) {
    }
}
