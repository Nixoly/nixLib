package dev.nixoly.nixlib.database;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.concurrent.ThreadGuard;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

public abstract class HikariDatabase implements Database {

    private static final Duration DEFAULT_CLOSE_TIMEOUT = Duration.ofSeconds(2);

    protected final HikariDataSource ds;
    private final ExecutorService asyncExecutor;
    private final Set<CompletableFuture<?>> pending = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean dataSourceCloseStarted = new AtomicBoolean();
    private final CountDownLatch dataSourceClosed = new CountDownLatch(1);
    private final AtomicReference<CompletableFuture<Boolean>> asyncClose = new AtomicReference<>();
    private final String poolName;
    private final DatabaseType type;
    private volatile long slowQueryNanos;

    protected HikariDatabase(HikariConfig config) {
        this(config, DatabaseType.fromJdbcUrl(config.getJdbcUrl()));
    }

    /**
     * @param config pool settings; a missing pool name becomes the bootstrapped plugin's name, or the
     *               type id when nixLib is not bootstrapped
     * @param type   the database behind the pool, or null when it is none of the built-in types
     */
    protected HikariDatabase(HikariConfig config, DatabaseType type) {
        String requestedName = config.getPoolName();
        if (requestedName == null || requestedName.isBlank()) {
            config.setPoolName(defaultPoolName(type));
        }
        this.type = type;
        this.ds = new HikariDataSource(config);
        this.poolName = config.getPoolName();
        int workerCount = Math.max(1, Math.min(4, config.getMaximumPoolSize()));
        AtomicInteger threadId = new AtomicInteger();
        this.asyncExecutor = Executors.newFixedThreadPool(
                workerCount,
                r -> {
                    Thread t = new Thread(r, poolName + "-worker-" + threadId.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                }
        );
    }

    private static String defaultPoolName(DatabaseType type) {
        if (NixLib.isBootstrapped()) {
            return NixLib.get().plugin().getName();
        }
        return type == null ? "database" : type.id();
    }

    @Override
    public Connection borrow() throws SQLException {
        return ds.getConnection();
    }

    @Override
    public void execute(String sql, Object... params) {
        ThreadGuard.blocking("Database.execute");
        long started = System.nanoTime();
        try (Connection c = borrow(); PreparedStatement ps = c.prepareStatement(sql)) {
            Statements.bind(ps, params);
            ps.execute();
        } catch (SQLException e) {
            throw new DatabaseException("execute failed: " + sql, e);
        } finally {
            reportIfSlow(sql, started);
        }
    }

    @Override
    public int update(String sql, Object... params) {
        ThreadGuard.blocking("Database.update");
        long started = System.nanoTime();
        try (Connection c = borrow(); PreparedStatement ps = c.prepareStatement(sql)) {
            Statements.bind(ps, params);
            return ps.executeUpdate();
        } catch (SQLException e) {
            throw new DatabaseException("update failed: " + sql, e);
        } finally {
            reportIfSlow(sql, started);
        }
    }

    @Override
    public <T> Optional<T> queryOne(String sql, RowMapper<T> mapper, Object... params) {
        ThreadGuard.blocking("Database.queryOne");
        long started = System.nanoTime();
        try (Connection c = borrow(); PreparedStatement ps = c.prepareStatement(sql)) {
            Statements.bind(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.ofNullable(mapper.map(rs)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new DatabaseException("queryOne failed: " + sql, e);
        } finally {
            reportIfSlow(sql, started);
        }
    }

    @Override
    public <T> List<T> queryMany(String sql, RowMapper<T> mapper, Object... params) {
        ThreadGuard.blocking("Database.queryMany");
        long started = System.nanoTime();
        List<T> out = new ArrayList<>();
        try (Connection c = borrow(); PreparedStatement ps = c.prepareStatement(sql)) {
            Statements.bind(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(mapper.map(rs));
            }
        } catch (SQLException e) {
            throw new DatabaseException("queryMany failed: " + sql, e);
        } finally {
            reportIfSlow(sql, started);
        }
        return out;
    }

    @Override
    public CompletableFuture<Void> executeAsync(String sql, Object... params) {
        return submitAsync(() -> {
            execute(sql, params);
            return null;
        });
    }

    @Override
    public CompletableFuture<Void> runAsync(Runnable task) {
        return submitAsync(() -> {
            task.run();
            return null;
        });
    }

    @Override
    public <T> CompletableFuture<Optional<T>> queryOneAsync(
            String sql, RowMapper<T> mapper, Object... params) {
        return submitAsync(() -> queryOne(sql, mapper, params));
    }

    @Override
    public <T> CompletableFuture<List<T>> queryManyAsync(String sql, RowMapper<T> mapper, Object... params) {
        return submitAsync(() -> queryMany(sql, mapper, params));
    }

    @Override
    public CompletableFuture<Integer> updateAsync(String sql, Object... params) {
        return submitAsync(() -> update(sql, params));
    }

    @Override
    public CompletableFuture<Long> insertAsync(String sql, Object... params) {
        return submitAsync(() -> insert(sql, params));
    }

    @Override
    public CompletableFuture<int[]> batchAsync(String sql, List<Object[]> rows) {
        return submitAsync(() -> batch(sql, rows));
    }

    @Override
    public <T> CompletableFuture<T> transactionAsync(TransactionCallback<T> work) {
        return submitAsync(() -> transaction(work));
    }

    /**
     * Inserts a row, or overwrites the non-key columns of the row with the same keys. {@code values}
     * line up with {@code columns}. The count is whatever the driver reports; MySQL counts an update as 2.
     *
     * @throws IllegalStateException when this pool's {@link #type()} is unknown
     */
    public int upsert(String table, List<String> keyColumns, List<String> columns, Object... values) {
        if (type == null) {
            throw new IllegalStateException("upsert needs a known database type, pool " + poolName + " has none");
        }
        if (values.length != columns.size()) {
            throw new IllegalArgumentException(columns.size() + " columns but " + values.length + " values");
        }
        return update(type.upsert(table, keyColumns, columns), values);
    }

    public HikariDatabase slowQueryThreshold(Duration threshold) {
        this.slowQueryNanos = threshold == null ? 0L : Math.max(0L, threshold.toNanos());
        return this;
    }

    @Override
    public long insert(String sql, Object... params) {
        long started = System.nanoTime();
        try {
            return Database.super.insert(sql, params);
        } finally {
            reportIfSlow(sql, started);
        }
    }

    @Override
    public Executor executor() {
        return asyncExecutor;
    }

    /** The database behind this pool, or null when its JDBC URL matches none of the built-in types. */
    public DatabaseType type() {
        return type;
    }

    /** The name Hikari logs this pool under. Worker threads are named after it. */
    public String poolName() {
        return poolName;
    }

    @Override
    public void close() {
        close(DEFAULT_CLOSE_TIMEOUT);
    }

    @Override
    public CompletableFuture<Boolean> closeAsync(Duration timeout) {
        CompletableFuture<Boolean> existing = asyncClose.get();
        if (existing != null) {
            return existing;
        }
        CompletableFuture<Boolean> created = new CompletableFuture<>();
        if (!asyncClose.compareAndSet(null, created)) {
            return asyncClose.get();
        }
        Thread closeThread = new Thread(() -> {
            try {
                created.complete(close(timeout));
            } catch (Throwable t) {
                created.completeExceptionally(t);
            }
        }, poolName + "-shutdown");
        closeThread.setDaemon(true);
        closeThread.start();
        return created;
    }

    @Override
    public boolean close(Duration timeout) {
        if (timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must not be negative");
        }
        long timeoutNanos = timeout.toNanos();
        long deadline = deadlineAfter(timeoutNanos);
        if (closed.compareAndSet(false, true)) {
            asyncExecutor.shutdown();
        }

        boolean drained = awaitExecutor(deadline);
        if (!drained) {
            int dropped = asyncExecutor.shutdownNow().size();
            if (dropped > 0) {
                NixLib.logger().warning("[" + poolName + "] queries still running after " + timeout.toMillis()
                        + " ms; " + dropped + " queued tasks dropped");
            }
            RejectedExecutionException failure = new RejectedExecutionException(
                    "Database closed before queued work completed: " + poolName);
            for (CompletableFuture<?> future : pending) {
                future.completeExceptionally(failure);
            }
        }

        startDataSourceClose();
        return drained && awaitDataSource(deadline);
    }

    public boolean isClosed() {
        return closed.get();
    }

    private void reportIfSlow(String sql, long started) {
        long limit = slowQueryNanos;
        if (limit <= 0L) {
            return;
        }
        long took = System.nanoTime() - started;
        if (took >= limit) {
            NixLib.logger().warning("[" + poolName + "] slow query (" + TimeUnit.NANOSECONDS.toMillis(took) + " ms): " + sql);
        }
    }

    private <T> CompletableFuture<T> submitAsync(Supplier<T> task) {
        if (closed.get()) {
            return CompletableFuture.failedFuture(
                    new RejectedExecutionException("Database is closed: " + poolName));
        }
        CompletableFuture<T> future = new CompletableFuture<>();
        pending.add(future);
        try {
            asyncExecutor.execute(() -> {
                try {
                    future.complete(task.get());
                } catch (Throwable t) {
                    future.completeExceptionally(t);
                } finally {
                    pending.remove(future);
                }
            });
        } catch (RejectedExecutionException e) {
            pending.remove(future);
            future.completeExceptionally(e);
        }
        return future;
    }

    private boolean awaitExecutor(long deadline) {
        if (asyncExecutor.isTerminated()) {
            return true;
        }
        long remaining = remainingNanos(deadline);
        if (remaining <= 0L) {
            return false;
        }
        try {
            return asyncExecutor.awaitTermination(remaining, TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void startDataSourceClose() {
        if (!dataSourceCloseStarted.compareAndSet(false, true)) {
            return;
        }
        Thread closeThread = new Thread(() -> {
            try {
                ds.close();
            } finally {
                dataSourceClosed.countDown();
            }
        }, poolName + "-close");
        closeThread.setDaemon(true);
        closeThread.start();
    }

    private boolean awaitDataSource(long deadline) {
        if (dataSourceClosed.getCount() == 0L) {
            return true;
        }
        long remaining = remainingNanos(deadline);
        if (remaining <= 0L) {
            return false;
        }
        try {
            return dataSourceClosed.await(remaining, TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static long deadlineAfter(long timeoutNanos) {
        long now = System.nanoTime();
        long deadline = now + timeoutNanos;
        return deadline < now ? Long.MAX_VALUE : deadline;
    }

    private static long remainingNanos(long deadline) {
        if (deadline == Long.MAX_VALUE) {
            return Long.MAX_VALUE;
        }
        return Math.max(0L, deadline - System.nanoTime());
    }
}
