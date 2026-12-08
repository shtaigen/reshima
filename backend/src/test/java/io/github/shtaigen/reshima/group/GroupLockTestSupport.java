package io.github.shtaigen.reshima.group;

import static org.assertj.core.api.Assertions.fail;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;

/**
 * Deterministic tests of the group lock (ADR-007): a holder transaction on its own JDBC connection takes a
 * conflicting lock; the test waits until PostgreSQL reports the request's session as blocked by the holder
 * ({@code pg_blocking_pids}), then ends the holder. No sleep is the signal. Every wait is bounded (10 s; the
 * holder has {@code lock_timeout} 15 s), and the holder is rolled back and closed in {@code finally}, so a
 * broken test fails instead of hanging.
 */
abstract class GroupLockTestSupport extends GroupApiTest {

    static final long WAIT_SECONDS = 10;

    @Autowired
    DataSource dataSource;

    ExecutorService pool;

    @BeforeEach
    void startPool() {
        pool = Executors.newSingleThreadExecutor();
    }

    @AfterEach
    void stopPool() {
        pool.shutdownNow();
    }

    Future<MvcResult> submit(RequestBuilder request) {
        return pool.submit(() -> mvc.perform(request).andReturn());
    }

    static MvcResult result(Future<MvcResult> request) throws Exception {
        try {
            return request.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            return fail("The request did not complete within " + WAIT_SECONDS + " s");
        }
    }

    /** Polls until a session is blocked by the holder's backend; fails after {@link #WAIT_SECONDS}. */
    void awaitBlockedBy(Holder holder) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < deadline) {
            if (count("select count(*) from pg_stat_activity where ? = any(pg_blocking_pids(pid))", holder.pid) > 0) {
                return;
            }
            Thread.sleep(20);
        }
        fail("No session was blocked by the holder within " + WAIT_SECONDS + " s");
    }

    /** A transaction on its own connection. Rolled back (unless committed) and closed by {@link #close()}. */
    final class Holder implements AutoCloseable {

        final Connection connection;
        final int pid;
        private boolean ended;

        Holder() throws SQLException {
            connection = dataSource.getConnection();
            boolean ok = false;
            try {
                connection.setAutoCommit(false);
                execute("set local lock_timeout = '15s'");
                try (PreparedStatement statement = connection.prepareStatement("select pg_backend_pid()");
                     ResultSet rs = statement.executeQuery()) {
                    rs.next();
                    pid = rs.getInt(1);
                }
                ok = true;
            } finally {
                if (!ok) {
                    connection.rollback();
                    connection.close();
                }
            }
        }

        void execute(String sql, Object... args) throws SQLException {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                for (int i = 0; i < args.length; i++) {
                    statement.setObject(i + 1, args[i]);
                }
                statement.execute();
            }
        }

        boolean isOpen() {
            return !ended;
        }

        void commit() throws SQLException {
            ended = true;
            connection.commit();
        }

        void rollback() throws SQLException {
            ended = true;
            connection.rollback();
        }

        @Override
        public void close() throws SQLException {
            try {
                if (!ended) {
                    connection.rollback();
                }
            } finally {
                connection.close();
            }
        }
    }
}
