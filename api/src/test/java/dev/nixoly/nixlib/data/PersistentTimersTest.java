package dev.nixoly.nixlib.data;

import com.zaxxer.hikari.HikariConfig;
import dev.nixoly.nixlib.database.DatabaseException;
import dev.nixoly.nixlib.database.DatabaseType;
import dev.nixoly.nixlib.database.HikariDatabase;
import dev.nixoly.nixlib.database.JdbcDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class PersistentTimersTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
    private final List<String> ran = new CopyOnWriteArrayList<>();
    private final String url = "jdbc:h2:mem:timers" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
    private HikariDatabase db;

    @BeforeEach
    void open() {
        db = JdbcDatabase.builder(DatabaseType.H2)
                .jdbcUrl(url)
                .build();
    }

    @AfterEach
    void close() {
        db.close();
    }

    @Test
    void runsJobsOnceTheyAreDueAndOnlyOnce() throws Exception {
        PersistentTimers timers = PersistentTimers.create(db, "timers", clock, Runnable::run)
                .handler("unban", job -> ran.add(job.payload()));
        timers.schedule("unban", "steve", Duration.ofMinutes(10)).get(5, TimeUnit.SECONDS);
        timers.schedule("unban", "alex", Duration.ofMinutes(30)).get(5, TimeUnit.SECONDS);

        assertThat(timers.poll().get(5, TimeUnit.SECONDS)).isZero();
        clock.advance(Duration.ofMinutes(15));
        assertThat(timers.poll().get(5, TimeUnit.SECONDS)).isEqualTo(1);
        assertThat(timers.poll().get(5, TimeUnit.SECONDS)).isZero();
        clock.advance(Duration.ofHours(1));
        timers.poll().get(5, TimeUnit.SECONDS);

        assertThat(ran).containsExactly("steve", "alex");
    }

    @Test
    void jobsSurviveARestartAndTwoServersNeverBothRunOne() throws Exception {
        PersistentTimers before = PersistentTimers.create(db, "timers", clock, Runnable::run);
        String id = before.schedule("reward", "x", Duration.ofSeconds(5)).get(5, TimeUnit.SECONDS);
        before.schedule("reward", "y", Duration.ofSeconds(5)).get(5, TimeUnit.SECONDS);
        assertThat(before.cancel(id).get(5, TimeUnit.SECONDS)).isTrue();
        clock.advance(Duration.ofMinutes(1));

        PersistentTimers serverA = PersistentTimers.create(db, "timers", clock, Runnable::run).handler("reward", job -> ran.add("a:" + job.payload()));
        PersistentTimers serverB = PersistentTimers.create(db, "timers", clock, Runnable::run).handler("reward", job -> ran.add("b:" + job.payload()));
        serverA.poll().get(5, TimeUnit.SECONDS);
        serverB.poll().get(5, TimeUnit.SECONDS);

        assertThat(ran).containsExactly("a:y");
    }

    @Test
    void jobsWithoutAHandlerWait() throws Exception {
        PersistentTimers timers = PersistentTimers.create(db, "timers", clock, Runnable::run);
        timers.schedule("later", "z", Duration.ZERO).get(5, TimeUnit.SECONDS);

        assertThat(timers.poll().get(5, TimeUnit.SECONDS)).isZero();
        assertThat(timers.pending("later").get(5, TimeUnit.SECONDS)).hasSize(1);

        timers.handler("later", job -> ran.add(job.payload()));
        timers.poll().get(5, TimeUnit.SECONDS);
        assertThat(ran).containsExactly("z");
    }

    @Test
    void failedDeleteLosesNoJob() throws Exception {
        try (FlakyDatabase flaky = new FlakyDatabase()) {
            PersistentTimers timers = PersistentTimers.create(flaky, "timers", clock, Runnable::run)
                    .handler("unban", job -> ran.add(job.payload()));
            for (String name : List.of("alex", "steve", "notch")) {
                timers.schedule("unban", name, Duration.ZERO).get(5, TimeUnit.SECONDS);
                clock.advance(Duration.ofSeconds(1));
            }

            flaky.failing = "WHERE id = ?";
            flaky.healthy = 1;
            assertThat(timers.poll()).failsWithin(5, TimeUnit.SECONDS);
            flaky.failing = null;
            timers.poll().get(5, TimeUnit.SECONDS);
        }

        assertThat(ran).containsExactly("alex", "steve", "notch");
    }

    @Test
    void stopPutsBackJobsThatDidNotStart() throws Exception {
        List<Runnable> nextTick = new CopyOnWriteArrayList<>();
        PersistentTimers stopped = PersistentTimers.create(db, "timers", clock, nextTick::add).handler("unban", job -> ran.add("old"));
        stopped.schedule("unban", "steve", Duration.ZERO).get(5, TimeUnit.SECONDS);
        assertThat(stopped.poll().get(5, TimeUnit.SECONDS)).isEqualTo(1);

        stopped.stop();
        nextTick.forEach(Runnable::run);
        db.close();

        assertThat(ran).isEmpty();
        try (HikariDatabase reopened = JdbcDatabase.builder(DatabaseType.H2).jdbcUrl(url).build()) {
            PersistentTimers.create(reopened, "timers", clock, Runnable::run).handler("unban", job -> ran.add(job.payload()))
                    .poll().get(5, TimeUnit.SECONDS);
        }
        assertThat(ran).containsExactly("steve");
    }

    @Test
    void tableIsCreatedOnceTheDatabaseIsBack() throws Exception {
        try (FlakyDatabase flaky = new FlakyDatabase()) {
            flaky.failing = "CREATE TABLE";
            PersistentTimers timers = PersistentTimers.create(flaky, "timers", clock, Runnable::run);
            assertThat(timers.schedule("unban", "steve", Duration.ZERO)).failsWithin(5, TimeUnit.SECONDS);

            flaky.failing = null;
            timers.schedule("unban", "alex", Duration.ZERO).get(5, TimeUnit.SECONDS);

            assertThat(timers.pending("unban").get(5, TimeUnit.SECONDS)).extracting(PersistentTimers.Job::payload).containsExactly("alex");
        }
    }

    static final class FlakyDatabase extends HikariDatabase {

        volatile String failing;
        volatile int healthy;

        FlakyDatabase() {
            super(config(), DatabaseType.H2);
        }

        private static HikariConfig config() {
            HikariConfig config = new HikariConfig();
            config.setJdbcUrl("jdbc:h2:mem:flaky" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
            return config;
        }

        private void check(String sql) {
            if (failing != null && sql.contains(failing) && healthy-- <= 0) {
                throw new DatabaseException("connection lost", new SQLException("reset"));
            }
        }

        @Override
        public void execute(String sql, Object... params) {
            check(sql);
            super.execute(sql, params);
        }

        @Override
        public int update(String sql, Object... params) {
            check(sql);
            return super.update(sql, params);
        }

        @Override
        public String dialect() {
            return "h2";
        }
    }

    static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
