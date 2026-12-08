package io.github.shtaigen.reshima.group;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;

/**
 * The group lock of membership changes (ADR-007 steps 1 and 2), tested deterministically: a holder
 * transaction on its own JDBC connection takes a conflicting lock; the test waits until PostgreSQL reports
 * the request's session as blocked by the holder ({@code pg_blocking_pids}), then releases the holder.
 * No sleep is the signal. Every wait is bounded (10 s; the holder has {@code lock_timeout} 15 s), and the
 * holder is rolled back and closed in {@code finally}, so a broken test fails instead of hanging.
 */
class MembershipLockTest extends GroupApiTest {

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

    /** ADMIN and MEMBER; the request in the tests is the ADMIN promoting the MEMBER. */
    record Pair(long group, TestUser admin, TestUser member) {
    }

    Pair pair() throws Exception {
        TestUser admin = newUser("Admin");
        TestUser member = newUser("Member");
        long group = createGroup(admin, "Locked");
        addMember(group, member, Role.MEMBER, DEFAULT_NOW.plusSeconds(60));
        return new Pair(group, admin, member);
    }

    @Test
    void adr007_forUpdateHeldOnTheGroup_changeWaits_thenCompletes() throws Exception {
        Pair p = pair();
        try (Holder holder = new Holder()) {
            holder.execute("select id from groups where id = ? for update", p.group());

            Future<MvcResult> request = submit(putRoleRequest(p.admin(), p.group(), p.member().id(), roleJson(Role.ADMIN)));
            awaitBlockedBy(holder);
            assertThat(request.isDone()).isFalse();
            assertThat(roleOf(p.group(), p.member())).isEqualTo("MEMBER");

            holder.rollback();
            assertThat(result(request).getResponse().getStatus()).isEqualTo(200);
        }
        assertThat(roleOf(p.group(), p.member())).isEqualTo("ADMIN");
    }

    /** FR-07 will insert memberships: the foreign key check takes FOR KEY SHARE on the group row. */
    @Test
    void adr007_foreignKeyShareHeldByAnInsert_changeWaits_soTheLockIsForUpdateNotForNoKeyUpdate() throws Exception {
        Pair p = pair();
        TestUser joining = newUser("Joining");
        try (Holder holder = new Holder()) {
            holder.execute("insert into memberships (group_id, user_id, role, joined_at) values (?, ?, 'MEMBER', ?)",
                    p.group(), joining.id(), Timestamp.from(DEFAULT_NOW));

            Future<MvcResult> request = submit(putRoleRequest(p.admin(), p.group(), p.member().id(), roleJson(Role.ADMIN)));
            awaitBlockedBy(holder);
            assertThat(request.isDone()).isFalse();

            holder.rollback();
            assertThat(result(request).getResponse().getStatus()).isEqualTo(200);
        }
        assertThat(roleOf(p.group(), p.member())).isEqualTo("ADMIN");
        assertThat(roleOf(p.group(), joining)).isNull();
    }

    /** Two ADMINs A and B, a MEMBER C. */
    record Trio(long group, TestUser a, TestUser b, TestUser c) {
    }

    Trio trio() throws Exception {
        TestUser a = newUser("A");
        TestUser b = newUser("B");
        TestUser c = newUser("C");
        long group = createGroup(a, "Race");
        addMember(group, b, Role.ADMIN, DEFAULT_NOW.plusSeconds(60));
        addMember(group, c, Role.MEMBER, DEFAULT_NOW.plusSeconds(120));
        return new Trio(group, a, b, c);
    }

    /**
     * ADR-007 step 2: A demotes B in a transaction that holds the group lock; B's request waits on the
     * lock. After A commits, the step 1 statement still returns B's old ADMIN row (as of its own start), so
     * the role must come from step 2: B gets 403.
     */
    @Test
    void adr007_callerDemotedWhileWaiting_403() throws Exception {
        Trio t = trio();
        MvcResult result = raceAgainstHolder(t, "update memberships set role = 'MEMBER' where group_id = ? and user_id = ?", true);

        assertThat(result.getResponse().getStatus()).isEqualTo(403);
        JSONAssert.assertEquals(FORBIDDEN, body(result), true);
        assertThat(roleOf(t.group(), t.b())).isEqualTo("MEMBER");
        assertThat(roleOf(t.group(), t.c())).isEqualTo("MEMBER");
    }

    /** The same race with A rolling back: only the demotion is removed, and B's request succeeds. */
    @Test
    void adr007_callerDemotionRolledBack_requestSucceeds() throws Exception {
        Trio t = trio();
        MvcResult result = raceAgainstHolder(t, "update memberships set role = 'MEMBER' where group_id = ? and user_id = ?", false);

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(roleOf(t.group(), t.b())).isEqualTo("ADMIN");
        assertThat(roleOf(t.group(), t.c())).isEqualTo("ADMIN");
    }

    /** ADR-007 step 2: A removes B while B's request waits on the lock: B gets 404, C is unchanged. */
    @Test
    void adr007_callerRemovedWhileWaiting_404() throws Exception {
        Trio t = trio();
        MvcResult result = raceAgainstHolder(t, "delete from memberships where group_id = ? and user_id = ?", true);

        assertThat(result.getResponse().getStatus()).isEqualTo(404);
        JSONAssert.assertEquals(NOT_FOUND, body(result), true);
        assertThat(roleOf(t.group(), t.b())).isNull();
        assertThat(roleOf(t.group(), t.c())).isEqualTo("MEMBER");
    }

    /**
     * A non-member's step 1 produces no row, so it locks nothing and does not wait: it gets 404 while the
     * holder still holds the group lock (BR-01: membership in the locking query itself).
     */
    @Test
    void br01_nonMember_doesNotWaitForTheGroupLock_404() throws Exception {
        Pair p = pair();
        TestUser outsider = newUser("Outsider");
        try (Holder holder = new Holder()) {
            holder.execute("select id from groups where id = ? for update", p.group());

            MvcResult result = result(submit(putRoleRequest(outsider, p.group(), p.member().id(), roleJson(Role.ADMIN))));

            assertThat(result.getResponse().getStatus()).isEqualTo(404);
            JSONAssert.assertEquals(NOT_FOUND, body(result), true);
            assertThat(holder.isOpen()).isTrue();
        }
        assertThat(roleOf(p.group(), p.member())).isEqualTo("MEMBER");
    }

    /** A (holder) locks the group and runs {@code sql} on B's membership; B promotes C and waits; A ends. */
    private MvcResult raceAgainstHolder(Trio t, String sql, boolean commit) throws Exception {
        try (Holder holder = new Holder()) {
            holder.execute("select id from groups where id = ? for update", t.group());
            holder.execute(sql, t.group(), t.b().id());

            Future<MvcResult> request = submit(putRoleRequest(t.b(), t.group(), t.c().id(), roleJson(Role.ADMIN)));
            awaitBlockedBy(holder);
            assertThat(request.isDone()).isFalse();

            if (commit) {
                holder.commit();
            } else {
                holder.rollback();
            }
            return result(request);
        }
    }

    private Future<MvcResult> submit(RequestBuilder request) {
        return pool.submit(() -> mvc.perform(request).andReturn());
    }

    private static MvcResult result(Future<MvcResult> request) throws Exception {
        try {
            return request.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            return fail("The request did not complete within " + WAIT_SECONDS + " s");
        }
    }

    /** Polls until a session is blocked by the holder's backend; fails after {@link #WAIT_SECONDS}. */
    private void awaitBlockedBy(Holder holder) throws InterruptedException {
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
