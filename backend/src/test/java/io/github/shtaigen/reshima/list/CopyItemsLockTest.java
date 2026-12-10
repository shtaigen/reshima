package io.github.shtaigen.reshima.list;

import static io.github.shtaigen.reshima.list.WeeklyCloseJobTest.FIRST_CLOSE;
import static io.github.shtaigen.reshima.list.WeeklyCloseJobTest.SECOND_CLOSE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import io.github.shtaigen.reshima.support.LockHolder;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The copy under the target list lock (ADR-007 Copy API, concurrency), tested deterministically: a
 * {@link LockHolder} holds the list lock (or does what an add or a group delete does), or the weekly close is paused
 * by {@code CLOSE_PROBE} while it holds the list lock. Every wait is seen through {@code pg_blocking_pids} and
 * bounded.
 */
class CopyItemsLockTest extends CopyApiTest {

    static final String LOCK_LIST = ListLockTest.LOCK_LIST;

    /** An archived week with Milk and Bread and an empty ACTIVE list. */
    record Fixture(Owner o, long week, long active, long milk, long bread) {
    }

    Fixture fixture() throws Exception {
        Owner o = owner("Mom");
        long milk = addedItem(o, "Milk");
        long bread = addedItem(o, "Bread");
        long active = closeAt(o.group(), FIRST_CLOSE);
        return new Fixture(o, o.list(), active, milk, bread);
    }

    /**
     * Polls until {@code sessions} sessions wait behind the backend {@code pid}, directly or through another waiter:
     * PostgreSQL queues the second waiter for a row behind the first one's tuple lock, so its
     * {@code pg_blocking_pids} names the first waiter, not the holder. Bounded.
     */
    void awaitBlockedCount(int pid, int sessions) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < deadline) {
            if (count("""
                    with recursive waiting(pid) as (
                        select a.pid from pg_stat_activity a where ? = any(pg_blocking_pids(a.pid))
                        union
                        select a.pid from pg_stat_activity a join waiting w on w.pid = any(pg_blocking_pids(a.pid))
                    )
                    select count(*) from waiting
                    """, pid) >= sessions) {
                return;
            }
            Thread.sleep(20);
        }
        fail(sessions + " sessions were not blocked by backend " + pid + " within " + WAIT_SECONDS + " s");
    }

    @Test
    void adr007_copyWaitsForTheListLock_thenCompletes() throws Exception {
        Fixture f = fixture();
        MvcResult result;
        try (LockHolder holder = holder()) {
            holder.execute(LOCK_LIST, f.active());
            Future<MvcResult> request = submit(copyRequest(f.o().user(), f.o().group(), f.active(),
                    copyJson(f.week(), f.milk())));
            awaitBlockedBy(holder);
            assertThat(request.isDone()).isFalse();
            assertThat(itemCount(f.active())).isZero();

            holder.rollback();
            result = result(request);
        }

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(itemCount(f.active())).isEqualTo(1);
        assertThat(revision(f.active())).isEqualTo(1);
    }

    /**
     * BR-12 race: the close of the target week (paused after its step 2, holding the list lock) commits while the
     * copy waits; the copy sees the archived row (EvalPlanQual) → 409, nothing written in any list.
     */
    @Test
    void br12_copyWaitedForWeeklyClose_409_nothingWrittenInEitherList() throws Exception {
        Fixture f = fixture();
        var weekBefore = snapshot(f.week());
        CLOSE_PROBE.pauseAt(f.o().group(), jdbc);
        CLOCK.set(SECOND_CLOSE);
        Future<Void> close = runInBackground(() -> {
            closeJob.run();
            return null;
        });
        int closeBackend = CLOSE_PROBE.awaitPaused();
        Future<MvcResult> copy = submit(copyRequest(f.o().user(), f.o().group(), f.active(),
                copyJson(f.week(), f.milk(), f.bread())));
        awaitBlockedBy(closeBackend);
        assertThat(copy.isDone()).isFalse();

        CLOSE_PROBE.release();
        awaitResult(close);
        MvcResult result = result(copy);

        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        JSONAssert.assertEquals(LIST_ARCHIVED, body(result), true);
        long third = activeListId(f.o().group());
        assertThat(third).isNotEqualTo(f.active());
        assertThat(listStatus(f.active())).isEqualTo("ARCHIVED");
        assertThat(itemCount(f.active())).isZero();
        assertThat(revision(f.active())).isZero();
        assertThat(itemCount(third)).isZero();
        assertThat(snapshot(f.week())).isEqualTo(weekBefore);
    }

    /**
     * BR-06 race: two copies of the same selection both wait for the holder; after it ends they run one after the
     * other on the list lock. The second reads the items after the first committed and raises the first's copies:
     * one row per item, quantities doubled, {@code revision} + 2. Without the lock both would insert.
     */
    @Test
    void br06_twoCopiesOfSameSelection_oneRowPerItem_quantitiesDoubled_revisionPlusTwo() throws Exception {
        Fixture f = fixture();
        String body = copyJson(f.week(), f.milk(), f.bread());
        MvcResult first;
        MvcResult second;
        try (LockHolder holder = holder()) {
            holder.execute(LOCK_LIST, f.active());
            Future<MvcResult> a = submit(copyRequest(f.o().user(), f.o().group(), f.active(), body));
            Future<MvcResult> b = runInBackground(() -> mvc.perform(
                    copyRequest(f.o().user(), f.o().group(), f.active(), body)).andReturn());
            awaitBlockedCount(holder.pid(), 2);
            assertThat(a.isDone()).isFalse();
            assertThat(b.isDone()).isFalse();

            holder.rollback();
            first = result(a);
            second = awaitResult(b);
        }

        assertThat(first.getResponse().getStatus()).as(body(first)).isEqualTo(200);
        assertThat(second.getResponse().getStatus()).as(body(second)).isEqualTo(200);
        List<java.util.Map<String, Object>> rows = itemRows(f.active());
        assertThat(rows).hasSize(2);
        assertThat(rows).extracting(row -> row.get("quantity"))
                .containsOnly(new BigDecimal("2.00"));
        assertThat(revision(f.active())).isEqualTo(2);
        List<Long> rowIds = rows.stream().map(row -> ((Number) row.get("id")).longValue()).toList();
        assertThat(List.of(responseIds(first, "created"), responseIds(second, "created")))
                .containsExactlyInAnyOrder(rowIds, List.of());
        assertThat(List.of(responseIds(first, "increased"), responseIds(second, "increased")))
                .containsExactlyInAnyOrder(rowIds, List.of());
    }

    /** An add of the same name and unit (the holder) commits while the copy waits: the copy raises that item. */
    @Test
    void br06_copyWaitedForAddOfSameNameAndUnit_raisesThatItem() throws Exception {
        Fixture f = fixture();
        Timestamp now = Timestamp.from(FIRST_CLOSE);
        MvcResult result;
        try (LockHolder holder = holder()) {
            holder.execute(LOCK_LIST, f.active());
            holder.execute(ListLockTest.INSERT_NEEDED_MILK, f.active(), f.o().user().id(), now, now);
            holder.execute("update week_lists set revision = revision + 1 where id = ?", f.active());
            Future<MvcResult> request = submit(copyRequest(f.o().user(), f.o().group(), f.active(),
                    copyJson(f.week(), f.milk())));
            awaitBlockedBy(holder);
            assertThat(request.isDone()).isFalse();

            holder.commit();
            result = result(request);
        }

        long holders = jdbc.queryForObject("select id from items where list_id = ?", Long.class, f.active());
        assertCopied(result, List.of(), List.of(holders));
        assertThat(quantity(holders)).isEqualTo(new BigDecimal("2.00"));
        assertThat(itemCount(f.active())).isEqualTo(1);
        assertThat(revision(f.active())).isEqualTo(2);
    }

    /** BR-01: a non-member's locking statement returns no row and does not wait → 404. */
    @Test
    void br01_nonMemberCopy_doesNotWait_404() throws Exception {
        Fixture f = fixture();
        TestUser outsider = newUser("Outsider");
        try (LockHolder holder = holder()) {
            holder.execute(LOCK_LIST, f.active());

            MvcResult result = result(submit(copyRequest(outsider, f.o().group(), f.active(),
                    copyJson(f.week(), f.milk()))));

            assertStatus(result, 404, NOT_FOUND);
            assertThat(holder.isOpen()).isTrue();
        }
        assertThat(itemCount(f.active())).isZero();
    }

    /** BR-03: the group is deleted (the only member left) while the copy waits → 404, not a 500. */
    @Test
    void br03_groupDeletedWhileCopyWaits_404() throws Exception {
        Fixture f = fixture();
        MvcResult result;
        try (LockHolder holder = holder()) {
            holder.execute(LOCK_LIST, f.active());
            holder.execute("delete from groups where id = ?", f.o().group());
            Future<MvcResult> request = submit(copyRequest(f.o().user(), f.o().group(), f.active(),
                    copyJson(f.week(), f.milk())));
            awaitBlockedBy(holder);
            assertThat(request.isDone()).isFalse();

            holder.commit();
            result = result(request);
        }

        assertStatus(result, 404, NOT_FOUND);
        assertThat(count("select count(*) from week_lists where group_id = ?", f.o().group())).isZero();
    }
}
