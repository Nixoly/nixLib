package dev.nixoly.nixlib.data;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.database.Database;
import dev.nixoly.nixlib.database.DatabaseException;
import dev.nixoly.nixlib.database.RowMapper;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import static org.assertj.core.api.Assertions.assertThat;

class PersistentTimersDisableTest {

    private final Rows db = new Rows();
    private final List<String> ran = new ArrayList<>();
    private ServerMock server;
    private PersistentTimers timers;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        NixLib.bootstrap(MockBukkit.createMockPlugin("nixlib"));
        timers = PersistentTimers.create(db, "timers").handler("unban", job -> ran.add(job.payload()));
        timers.schedule("unban", "steve", Duration.ZERO).join();
    }

    @AfterEach
    void tearDown() {
        NixLib.shutdown();
        MockBukkit.unmock();
    }

    @Test
    void jobsRunOnTheNextTick() {
        timers.poll().join();
        assertThat(ran).isEmpty();

        server.getScheduler().performOneTick();

        assertThat(ran).containsExactly("steve");
        assertThat(db.stored).isEmpty();
    }

    @Test
    void claimedJobIsPutBackWhenThePluginIsDisabled() {
        timers.start(Duration.ofMinutes(1));
        timers.poll().join();
        server.getPluginManager().callEvent(new PluginDisableEvent(MockBukkit.createMockPlugin("other")));
        assertThat(db.stored).isEmpty();

        Plugin plugin = NixLib.get().plugin();
        server.getPluginManager().callEvent(new PluginDisableEvent(plugin));
        server.getPluginManager().disablePlugin(plugin);

        assertThat(db.stored).hasSize(1);
        assertThat(ran).isEmpty();
    }

    @Test
    void jobStaysStoredWhenThePluginIsAlreadyDisabled() {
        server.getPluginManager().disablePlugin(NixLib.get().plugin());

        timers.poll().join();

        assertThat(db.stored).hasSize(1);
    }

    private static final class Rows implements Database {

        private final Map<Object, Object[]> stored = new LinkedHashMap<>();

        @Override
        public int update(String sql, Object... params) {
            if (sql.startsWith("DELETE")) {
                return stored.remove(params[0]) == null ? 0 : 1;
            }
            stored.put(params[0], params);
            return 1;
        }

        @Override
        public int[] batch(String sql, List<Object[]> rows) {
            return rows.stream().mapToInt(row -> update(sql, row)).toArray();
        }

        @Override
        public <T> List<T> queryMany(String sql, RowMapper<T> mapper, Object... params) {
            List<T> out = new ArrayList<>();
            for (Object[] row : List.copyOf(stored.values())) {
                ResultSet values = (ResultSet) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{ResultSet.class},
                        (proxy, method, args) -> method.getName().equals("wasNull") ? false : row[(int) args[0] - 1]);
                try {
                    out.add(mapper.map(values));
                } catch (SQLException e) {
                    throw new DatabaseException(sql, e);
                }
            }
            return out;
        }

        @Override
        public <T> CompletableFuture<List<T>> queryManyAsync(String sql, RowMapper<T> mapper, Object... params) {
            return CompletableFuture.completedFuture(queryMany(sql, mapper, params));
        }

        @Override
        public <T> Optional<T> queryOne(String sql, RowMapper<T> mapper, Object... params) {
            return queryMany(sql, mapper, params).stream().findFirst();
        }

        @Override
        public void execute(String sql, Object... params) {
        }

        @Override
        public CompletableFuture<Void> executeAsync(String sql, Object... params) {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public Connection borrow() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Executor executor() {
            return Runnable::run;
        }

        @Override
        public String dialect() {
            return "h2";
        }

        @Override
        public void close() {
        }
    }
}
