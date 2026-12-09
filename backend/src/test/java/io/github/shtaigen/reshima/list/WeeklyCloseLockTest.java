package io.github.shtaigen.reshima.list;

import static io.github.shtaigen.reshima.list.WeeklyCloseJobTest.FIRST_CLOSE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import io.github.shtaigen.reshima.support.LockHolder;
import java.util.concurrent.Future;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.skyscreamer.jsonassert.JSONAssert;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The locks of the weekly close (ADR-011 "Close job", concurrency), tested deterministically: either a
 * {@link LockHolder} holds a lock the close needs, or the close itself is paused by {@code CLOSE_PROBE} while it
 * holds the group lock and the list lock. Every wait is seen through {@code pg_blocking_pids} and bounded.
 */
@ExtendWith(OutputCaptureExtension.class)
class WeeklyCloseLockTest extends ListApiTest {

    static final String LOCK_LIST = ListLockTest.LOCK_LIST;

    /** One run of the job on a thread of its own, at {@link WeeklyCloseJobTest#FIRST_CLOSE}. */
    Future<Void> runCloseInBackground() {
        CLOCK.set(FIRST_CLOSE);
        return runInBackground(() -> {
            closeJob.run();
            return null;
        });
    }

    static boolean loggedError(CapturedOutput output, long groupId) {
        return Pattern.compile("Weekly close failed for group " + groupId + "\\R").matcher(output.getAll()).find();
    }

    /**
     * An item change (the holder: the list lock and {@code revision + 1}, as an add does) commits while the
     * close waits at step 2: the close archives the list with the raised revision. Without the list lock it would
     * write the stale revision back.
     */
    @Test
    void adr011_closeWaitsForItemChange_archivesWithRaisedRevision() throws Exception {
        Owner o = owner("Mom");
        addedItem(o, "Milk");
        long revision = revision(o.list());

        try (LockHolder holder = holder()) {
            holder.execute(LOCK_LIST, o.list());
            holder.execute("update week_lists set revision = revision + 1 where id = ?", o.list());

            Future<Void> close = runCloseInBackground();
            awaitBlockedBy(holder);
            assertThat(close.isDone()).isFalse();

            holder.commit();
            awaitResult(close);
        }

        assertThat(listStatus(o.list())).isEqualTo("ARCHIVED");
        assertThat(revision(o.list())).isEqualTo(revision + 1);
        assertThat(activeListId(o.group())).isNotEqualTo(o.list());
    }

    /**
     * BR-12 race: the close holds the list lock (paused after step 2); an add through the API waits for the
     * close's backend; after the close commits, the add sees the archived list (EvalPlanQual) → 409, nothing
     * written.
     */
    @Test
    void br12_itemChangeWaitsForClose_409ListArchived() throws Exception {
        Owner o = owner("Mom");
        addedItem(o, "Milk");
        CLOSE_PROBE.pauseAt(o.group(), jdbc);

        Future<Void> close = runCloseInBackground();
        int closeBackend = CLOSE_PROBE.awaitPaused();
        Future<MvcResult> add = submit(addItemRequest(o.user(), o.group(), o.list(), nameJson("Bread")));
        awaitBlockedBy(closeBackend);
        assertThat(add.isDone()).isFalse();

        CLOSE_PROBE.release();
        awaitResult(close);
        MvcResult result = result(add);

        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        JSONAssert.assertEquals(LIST_ARCHIVED, body(result), true);
        assertThat(itemCount(o.list())).isEqualTo(1);
        assertThat(listStatus(o.list())).isEqualTo("ARCHIVED");
        assertThat(itemCount(activeListId(o.group()))).isZero();
    }

    /**
     * BR-03 with the close first: the close holds the group and the list (paused after step 2); the only member
     * leaves through the API and waits for the close's backend at the group lock. The close commits, then the
     * leave deletes the group with both lists. No deadlock, no ERROR. Without the close's group lock the two
     * would deadlock (the leave waits for the list row, the close's insert for the group at its foreign key).
     */
    @Test
    void br03_onlyMemberLeavesWhileCloseHoldsGroup_closeCommits_leave204_bothListsGone_noError(CapturedOutput output)
            throws Exception {
        Owner o = owner("Mom");
        CLOSE_PROBE.pauseAt(o.group(), jdbc);

        Future<Void> close = runCloseInBackground();
        int closeBackend = CLOSE_PROBE.awaitPaused();
        Future<MvcResult> leave = submit(bearer(
                delete("/api/groups/" + o.group() + "/members/" + o.user().id()), o.user().token()));
        awaitBlockedBy(closeBackend);
        assertThat(leave.isDone()).isFalse();

        CLOSE_PROBE.release();
        awaitResult(close);
        MvcResult result = result(leave);

        assertThat(result.getResponse().getStatus()).isEqualTo(204);
        assertThat(output.getAll()).contains("Weekly close: group " + o.group() + " list " + o.list() + " archived");
        assertThat(loggedError(output, o.group())).isFalse();
        assertThat(count("select count(*) from groups where id = ?", o.group())).isZero();
        assertThat(count("select count(*) from week_lists where group_id = ?", o.group())).isZero();
    }

    /**
     * BR-03 with the leave first: the holder does what the leave does (the group lock, then the delete; an API
     * request cannot be paused inside its transaction). The close waits at step 1; after the commit it finds no
     * group row → skip (DEBUG), no ERROR, nothing of the group left.
     */
    @Test
    void br03_groupDeletedWhileCloseWaitsForGroupLock_skip_noError(CapturedOutput output) throws Exception {
        Owner o = owner("Mom");
        Logger jobLog = (Logger) LoggerFactory.getLogger(WeeklyCloseJob.class);
        Level before = jobLog.getLevel();
        jobLog.setLevel(Level.DEBUG);
        try (LockHolder holder = holder()) {
            holder.execute("select id from groups where id = ? for update", o.group());
            holder.execute("delete from groups where id = ?", o.group());

            Future<Void> close = runCloseInBackground();
            awaitBlockedBy(holder);
            assertThat(close.isDone()).isFalse();

            holder.commit();
            awaitResult(close);
        } finally {
            jobLog.setLevel(before);
        }

        assertThat(output.getAll()).contains("Weekly close skipped group " + o.group() + ": NO_GROUP");
        assertThat(loggedError(output, o.group())).isFalse();
        assertThat(count("select count(*) from week_lists where group_id = ?", o.group())).isZero();
    }

    /**
     * A second run that waited for the first (paused after step 2, holding the group lock) finds no due list at
     * step 2 → skip (DEBUG). Both lists keep the first run's {@code xmin}: the archive and the insert were one
     * transaction, and the second run wrote nothing.
     */
    @Test
    void adr011_secondRunWaitedForFirst_skips(CapturedOutput output) throws Exception {
        Owner o = owner("Mom");
        Logger jobLog = (Logger) LoggerFactory.getLogger(WeeklyCloseJob.class);
        Level before = jobLog.getLevel();
        jobLog.setLevel(Level.DEBUG);
        try {
            CLOSE_PROBE.pauseAt(o.group(), jdbc);
            Future<Void> first = runCloseInBackground();
            int firstBackend = CLOSE_PROBE.awaitPaused();
            Future<Void> second = runCloseInBackground();
            awaitBlockedBy(firstBackend);
            assertThat(second.isDone()).isFalse();

            CLOSE_PROBE.release();
            awaitResult(first);
            awaitResult(second);
        } finally {
            jobLog.setLevel(before);
        }

        long next = activeListId(o.group());
        assertThat(listStatus(o.list())).isEqualTo("ARCHIVED");
        assertThat(count("select count(*) from week_lists where group_id = ?", o.group())).isEqualTo(2);
        assertThat(xmin("week_lists", next)).isEqualTo(xmin("week_lists", o.list()));
        assertThat(output.getAll()).contains("Weekly close skipped group " + o.group() + ": NOT_DUE");
        assertThat(loggedError(output, o.group())).isFalse();
    }
}
