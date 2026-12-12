package io.github.shtaigen.reshima.group;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import io.github.shtaigen.reshima.support.LockHolder;
import java.sql.Timestamp;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;

/**
 * The group lock of invites (ADR-007), with a holder transaction ({@link LockHolder}): join locks
 * the group through the invite and reads the invite again (steps 1 and 2); create and revoke use the lock
 * of membership changes.
 */
class InviteLockTest extends GroupApiTest {

    /** An ADMIN who is the only member, one invite, and a user who wants to join. */
    record Fixture(long group, TestUser admin, CreatedInvite invite, TestUser joiner) {
    }

    Fixture fixture() throws Exception {
        TestUser admin = newUser("Admin");
        long group = createGroup(admin, "Locked");
        return new Fixture(group, admin, createInvite(admin, group), newUser("Joiner"));
    }

    RequestBuilder joinOf(Fixture f) {
        return joinRequest(f.joiner(), codeJson(f.invite().code()));
    }

    static final String LOCK_GROUP = "select id from groups where id = ? for update";

    // --- join ---

    @Test
    void adr007_joinWaitsForTheGroupLock_thenCompletes() throws Exception {
        Fixture f = fixture();
        try (LockHolder holder = holder()) {
            holder.execute(LOCK_GROUP, f.group());

            Future<MvcResult> request = submit(joinOf(f));
            awaitBlockedBy(holder);
            assertThat(request.isDone()).isFalse();
            assertThat(membershipsOf(f.joiner())).isZero();

            holder.rollback();
            assertThat(result(request).getResponse().getStatus()).isEqualTo(200);
        }
        assertThat(roleOf(f.group(), f.joiner())).isEqualTo("MEMBER");
    }

    /**
     * BR-03 race: the only member leaves (the group is deleted) while a join waits. Under Read Committed the
     * join's locking statement skips the deleted group row → 404, not a foreign key failure (500).
     */
    @Test
    void adr007_groupDeletedWhileJoinWaits_404_noMembership() throws Exception {
        Fixture f = fixture();
        MvcResult result = joinAgainstHolder(f, "delete from groups where id = ?", true, f.group());

        assertThat(result.getResponse().getStatus()).isEqualTo(404);
        JSONAssert.assertEquals(NOT_FOUND, body(result), true);
        assertThat(count("select count(*) from groups where id = ?", f.group())).isZero();
        assertThat(membershipsOf(f.joiner())).isZero();
    }

    @Test
    void adr007_groupDeletionRolledBack_joinSucceeds() throws Exception {
        Fixture f = fixture();
        MvcResult result = joinAgainstHolder(f, "delete from groups where id = ?", false, f.group());

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(roleOf(f.group(), f.joiner())).isEqualTo("MEMBER");
    }

    /**
     * Step 2: the invite is revoked while the join waits. The locking statement still returns the invite row
     * as of its own start; the re-read sees the revoke → 404.
     */
    @Test
    void adr007_inviteRevokedWhileJoinWaits_404_noMembership() throws Exception {
        Fixture f = fixture();
        MvcResult result = joinAgainstHolder(f, "update invites set revoked_at = ? where id = ?", true,
                Timestamp.from(DEFAULT_NOW), f.invite().id());

        assertThat(result.getResponse().getStatus()).isEqualTo(404);
        JSONAssert.assertEquals(NOT_FOUND, body(result), true);
        assertThat(membershipsOf(f.joiner())).isZero();
    }

    @Test
    void adr007_revokeRolledBack_joinSucceeds() throws Exception {
        Fixture f = fixture();
        MvcResult result = joinAgainstHolder(f, "update invites set revoked_at = ? where id = ?", false,
                Timestamp.from(DEFAULT_NOW), f.invite().id());

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(roleOf(f.group(), f.joiner())).isEqualTo("MEMBER");
    }

    /** A double tap: the first join (holder) commits while the second waits; the second sees it in step 3. */
    @Test
    void adr007_doubleTap_secondJoinSeesTheFirst_200_exactlyOneMembership() throws Exception {
        Fixture f = fixture();
        MvcResult result = joinAgainstHolder(f,
                "insert into memberships (group_id, user_id, role, joined_at) values (?, ?, 'MEMBER', ?)", true,
                f.group(), f.joiner().id(), Timestamp.from(DEFAULT_NOW));

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JSONAssert.assertEquals("{\"id\":" + f.group() + ",\"name\":\"Locked\",\"role\":\"MEMBER\","
                + DEFAULT_SCHEDULE_JSON + "}", body(result), true);
        assertThat(count("select count(*) from memberships where group_id = ? and user_id = ?", f.group(), f.joiner().id()))
                .isEqualTo(1);
    }

    /** The holder locks the group, runs {@code sql}, the join waits; then the holder commits or rolls back. */
    private MvcResult joinAgainstHolder(Fixture f, String sql, boolean commit, Object... args) throws Exception {
        try (LockHolder holder = holder()) {
            holder.execute(LOCK_GROUP, f.group());
            holder.execute(sql, args);

            Future<MvcResult> request = submit(joinOf(f));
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

    // --- a join in flight against the only member leaving (BR-03) ---

    /**
     * The opposite order: a join (holder) inserted its membership, so its foreign key check holds FOR KEY
     * SHARE on the group row. The only ADMIN, who was the only member, leaves: the leave waits, and after
     * the join commits the leaver is no longer the only member → 409 LAST_ADMIN, the group stays.
     */
    @Test
    void br03_joinCommittedWhileTheOnlyMemberLeaves_409LastAdmin_groupStays() throws Exception {
        Fixture f = fixture();
        MvcResult result = leaveAgainstJoiningHolder(f, true);

        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        JSONAssert.assertEquals(LAST_ADMIN, body(result), true);
        assertThat(count("select count(*) from groups where id = ?", f.group())).isEqualTo(1);
        assertThat(roleOf(f.group(), f.admin())).isEqualTo("ADMIN");
        assertThat(roleOf(f.group(), f.joiner())).isEqualTo("MEMBER");
    }

    @Test
    void br03_joinRolledBackWhileTheOnlyMemberLeaves_204_groupDeleted() throws Exception {
        Fixture f = fixture();
        MvcResult result = leaveAgainstJoiningHolder(f, false);

        assertThat(result.getResponse().getStatus()).isEqualTo(204);
        assertThat(count("select count(*) from groups where id = ?", f.group())).isZero();
        assertThat(count("select count(*) from invites where group_id = ?", f.group())).isZero();
    }

    private MvcResult leaveAgainstJoiningHolder(Fixture f, boolean commit) throws Exception {
        try (LockHolder holder = holder()) {
            holder.execute("insert into memberships (group_id, user_id, role, joined_at) values (?, ?, 'MEMBER', ?)",
                    f.group(), f.joiner().id(), Timestamp.from(DEFAULT_NOW));

            Future<MvcResult> request = submit(bearer(delete("/api/groups/" + f.group() + "/members/" + f.admin().id()),
                    f.admin().token()));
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

    // --- create and revoke ---

    @Test
    void adr007_createWaitsForTheGroupLock_thenCompletes() throws Exception {
        Fixture f = fixture();
        try (LockHolder holder = holder()) {
            holder.execute(LOCK_GROUP, f.group());

            Future<MvcResult> request = submit(bearer(post("/api/groups/" + f.group() + "/invites"), f.admin().token()));
            awaitBlockedBy(holder);
            assertThat(request.isDone()).isFalse();
            assertThat(count("select count(*) from invites where group_id = ?", f.group())).isEqualTo(1);

            holder.rollback();
            assertThat(result(request).getResponse().getStatus()).isEqualTo(201);
        }
        assertThat(count("select count(*) from invites where group_id = ?", f.group())).isEqualTo(2);
    }

    @Test
    void adr007_revokeWaitsForTheGroupLock_thenCompletes() throws Exception {
        Fixture f = fixture();
        try (LockHolder holder = holder()) {
            holder.execute(LOCK_GROUP, f.group());

            Future<MvcResult> request = submit(bearer(delete("/api/groups/" + f.group() + "/invites/" + f.invite().id()),
                    f.admin().token()));
            awaitBlockedBy(holder);
            assertThat(request.isDone()).isFalse();
            assertThat(instant("select revoked_at from invites where id = ?", f.invite().id())).isNull();

            holder.rollback();
            assertThat(result(request).getResponse().getStatus()).isEqualTo(204);
        }
        assertThat(instant("select revoked_at from invites where id = ?", f.invite().id())).isEqualTo(DEFAULT_NOW);
    }

    /** BR-01: a non-member's locking statement returns no row, locks nothing and does not wait → 404. */
    @Test
    void br01_nonMemberCreate_doesNotWaitForTheGroupLock_404() throws Exception {
        Fixture f = fixture();
        TestUser outsider = newUser("Outsider");
        try (LockHolder holder = holder()) {
            holder.execute(LOCK_GROUP, f.group());

            MvcResult result = result(submit(bearer(post("/api/groups/" + f.group() + "/invites"), outsider.token())));

            assertThat(result.getResponse().getStatus()).isEqualTo(404);
            JSONAssert.assertEquals(NOT_FOUND, body(result), true);
            assertThat(holder.isOpen()).isTrue();
        }
        assertThat(count("select count(*) from invites where group_id = ?", f.group())).isEqualTo(1);
    }
}
