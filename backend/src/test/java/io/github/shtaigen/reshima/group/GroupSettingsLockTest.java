package io.github.shtaigen.reshima.group;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.shtaigen.reshima.support.LockHolder;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The group lock of the settings {@code PUT} (ADR-007 "Group settings": steps 1 and 2 of membership changes)
 * and its race with the weekly close (ADR-011), tested deterministically: a {@link LockHolder} or the close
 * paused by {@code CLOSE_PROBE} holds the group row; every wait is seen through {@code pg_blocking_pids} and is
 * bounded.
 */
class GroupSettingsLockTest extends GroupApiTest {

    static final String LOCK_GROUP = "select id from groups where id = ? for update";
    static final String NEW_SCHEDULE = settingsJson("Home", "MONDAY", "07:30", "America/New_York");
    /** Monday 07:30 New York (EST, UTC-5) after {@code FIRST_CLOSE} and after {@code SECOND_CLOSE}. */
    static final Instant MONDAY_AFTER_FIRST = Instant.parse("2026-12-14T12:30:00Z");
    static final Instant MONDAY_AFTER_SECOND = Instant.parse("2026-12-21T12:30:00Z");

    record Fixture(long group, TestUser admin) {
    }

    Fixture fixture() throws Exception {
        TestUser admin = newUser("Admin");
        return new Fixture(createGroup(admin, "Home"), admin);
    }

    @Test
    void adr007_putWaitsForTheGroupLock_thenCompletes() throws Exception {
        Fixture f = fixture();
        Map<String, Object> before = groupRow(f.group());
        try (LockHolder holder = holder()) {
            holder.execute(LOCK_GROUP, f.group());

            Future<MvcResult> request = submit(settingsRequest(f.admin(), f.group(), NEW_SCHEDULE));
            awaitBlockedBy(holder);
            assertThat(request.isDone()).isFalse();
            assertThat(groupRow(f.group())).isEqualTo(before);

            holder.rollback();
            assertThat(result(request).getResponse().getStatus()).isEqualTo(200);
        }
        assertThat(groupRow(f.group())).containsEntry("close_day_of_week", "MONDAY")
                .containsEntry("close_local_time", "07:30:00").containsEntry("time_zone", "America/New_York");
    }

    /** Two ADMINs A and B; the request is B's. */
    record Pair(long group, TestUser a, TestUser b) {
    }

    Pair pair() throws Exception {
        TestUser a = newUser("A");
        TestUser b = newUser("B");
        long group = createGroup(a, "Home");
        addMember(group, b, Role.ADMIN, DEFAULT_NOW.plusSeconds(60));
        return new Pair(group, a, b);
    }

    /** A (holder) locks the group and demotes B; B's {@code PUT} waits; A commits or rolls back. */
    private MvcResult demotionRace(Pair p, boolean commit) throws Exception {
        try (LockHolder holder = holder()) {
            holder.execute(LOCK_GROUP, p.group());
            holder.execute("update memberships set role = 'MEMBER' where group_id = ? and user_id = ?",
                    p.group(), p.b().id());

            Future<MvcResult> request = submit(settingsRequest(p.b(), p.group(), NEW_SCHEDULE));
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

    /**
     * ADR-007 step 2: the locking statement returns B's old ADMIN row (as of its own start), so the decision
     * must come from the role read again: 403, nothing written.
     */
    @Test
    void adr007_callerDemotedWhileWaiting_403_nothingWritten() throws Exception {
        Pair p = pair();
        Map<String, Object> before = groupRow(p.group());

        MvcResult result = demotionRace(p, true);

        assertThat(result.getResponse().getStatus()).isEqualTo(403);
        JSONAssert.assertEquals(FORBIDDEN, body(result), true);
        assertThat(groupRow(p.group())).isEqualTo(before);
    }

    @Test
    void adr007_callerDemotionRolledBack_200() throws Exception {
        Pair p = pair();

        MvcResult result = demotionRace(p, false);

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(groupRow(p.group())).containsEntry("close_day_of_week", "MONDAY");
    }

    /**
     * ADR-011, the close first: the close holds the group and the list (paused after its step 2); the {@code PUT}
     * waits for the close's backend. The list the close created keeps the old schedule; the group has the new one
     * after the {@code PUT}; the next close uses it.
     */
    @Test
    void adr011_closeFirst_putWaits_createdListKeepsOldSchedule_nextCloseUsesNew() throws Exception {
        Fixture f = fixture();
        long first = activeListId(f.group());
        CLOSE_PROBE.pauseAt(f.group(), jdbc);
        CLOCK.set(FIRST_CLOSE);
        Future<Void> close = runInBackground(() -> {
            closeJob.run();
            return null;
        });
        int closeBackend = CLOSE_PROBE.awaitPaused();

        Future<MvcResult> request = submit(settingsRequest(f.admin(), f.group(), NEW_SCHEDULE));
        awaitBlockedBy(closeBackend);
        assertThat(request.isDone()).isFalse();

        CLOSE_PROBE.release();
        awaitResult(close);
        assertThat(result(request).getResponse().getStatus()).isEqualTo(200);

        assertThat(listStatus(first)).isEqualTo("ARCHIVED");
        long second = activeListId(f.group());
        assertThat(closesAt(second)).isEqualTo(SECOND_CLOSE);
        assertThat(groupRow(f.group())).containsEntry("close_day_of_week", "MONDAY")
                .containsEntry("time_zone", "America/New_York");

        runCloseAt(SECOND_CLOSE);

        assertThat(listStatus(second)).isEqualTo("ARCHIVED");
        assertThat(closesAt(activeListId(f.group()))).isEqualTo(MONDAY_AFTER_SECOND);
    }

    /**
     * ADR-011, the settings first: a transaction holds the group lock and has changed the schedule, not yet
     * committed; the close waits at its step 1 and, after the commit, reads the new schedule. The holder does in
     * SQL what the {@code PUT} does (the same {@code for update} of the group row, then an {@code update groups}
     * of the schedule columns): an API request cannot be paused inside its transaction. The claim tested is the
     * close's: its locking read returns the latest committed version of the row after the wait.
     */
    @Test
    void adr011_settingsFirst_closeWaits_newListFollowsNewSchedule() throws Exception {
        Instant closesAt = settingsFirstRace(true);
        assertThat(closesAt).isEqualTo(MONDAY_AFTER_FIRST);
    }

    @Test
    void adr011_settingsFirstRolledBack_newListFollowsOldSchedule() throws Exception {
        Instant closesAt = settingsFirstRace(false);
        assertThat(closesAt).isEqualTo(SECOND_CLOSE);
    }

    private Instant settingsFirstRace(boolean commit) throws Exception {
        Fixture f = fixture();
        long first = activeListId(f.group());
        try (LockHolder holder = holder()) {
            holder.execute(LOCK_GROUP, f.group());
            holder.execute("""
                    update groups set close_day_of_week = 'MONDAY', close_local_time = '07:30',
                        time_zone = 'America/New_York'
                    where id = ?
                    """, f.group());

            CLOCK.set(FIRST_CLOSE);
            Future<Void> close = runInBackground(() -> {
                closeJob.run();
                return null;
            });
            awaitBlockedBy(holder);
            assertThat(close.isDone()).isFalse();
            assertThat(listStatus(first)).isEqualTo("ACTIVE");

            if (commit) {
                holder.commit();
            } else {
                holder.rollback();
            }
            awaitResult(close);
        }
        assertThat(listStatus(first)).isEqualTo("ARCHIVED");
        return closesAt(activeListId(f.group()));
    }

    /** BR-01: a non-member's locking statement returns no row and does not wait → 404 while the lock is held. */
    @Test
    void br01_nonMember_doesNotWaitForTheGroupLock_404() throws Exception {
        Fixture f = fixture();
        TestUser outsider = newUser("Outsider");
        Map<String, Object> before = groupRow(f.group());
        try (LockHolder holder = holder()) {
            holder.execute(LOCK_GROUP, f.group());

            MvcResult result = result(submit(settingsRequest(outsider, f.group(), NEW_SCHEDULE)));

            assertThat(result.getResponse().getStatus()).isEqualTo(404);
            JSONAssert.assertEquals(NOT_FOUND, body(result), true);
            assertThat(holder.isOpen()).isTrue();
        }
        assertThat(groupRow(f.group())).isEqualTo(before);
    }
}
