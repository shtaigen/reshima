package io.github.shtaigen.reshima.group;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.shtaigen.reshima.support.DataApiTest;
import io.github.shtaigen.reshima.support.LockHolder;
import java.sql.Timestamp;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The group lock of membership changes (ADR-007 steps 1 and 2), tested deterministically with a holder
 * transaction ({@link LockHolder}, {@link DataApiTest#awaitBlockedBy}).
 */
class MembershipLockTest extends GroupApiTest {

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
        try (LockHolder holder = holder()) {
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
        try (LockHolder holder = holder()) {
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
        try (LockHolder holder = holder()) {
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
        try (LockHolder holder = holder()) {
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
}
