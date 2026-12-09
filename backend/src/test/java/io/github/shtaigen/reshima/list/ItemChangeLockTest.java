package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.shtaigen.reshima.group.Role;
import io.github.shtaigen.reshima.support.LockHolder;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The list lock of the delta and the status (ADR-007 quantity and status step 1; ADR-008; BR-09), tested
 * deterministically: a holder transaction locks the list row ({@link LockHolder}) and makes a concurrent
 * change; the request waits until PostgreSQL reports it blocked ({@code pg_blocking_pids}); then the holder
 * commits or rolls back. Every wait is bounded.
 */
class ItemChangeLockTest extends ListApiTest {

    static final String LOCK_LIST = ListLockTest.LOCK_LIST;

    /** The holder locks the list and runs {@code sqls}; {@code request} waits; then the holder ends. */
    MvcResult againstHolder(Owner o, MockHttpServletRequestBuilder request, boolean commit, HolderWork work)
            throws Exception {
        try (LockHolder holder = holder()) {
            holder.execute(LOCK_LIST, o.list());
            work.run(holder);

            Future<MvcResult> pending = submit(request);
            awaitBlockedBy(holder);
            assertThat(pending.isDone()).isFalse();

            if (commit) {
                holder.commit();
            } else {
                holder.rollback();
            }
            return result(pending);
        }
    }

    interface HolderWork {
        void run(LockHolder holder) throws Exception;
    }

    MockHttpServletRequestBuilder delta(Owner o, long item, String delta) {
        return changeQuantityRequest(o.user(), o.group(), o.list(), item, deltaJson(delta));
    }

    @Test
    void adr007_deltaWaitsForTheListLock_thenCompletes() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");
        long revision = revision(o.list());

        MvcResult result = againstHolder(o, delta(o, item, "1"), false, holder ->
                assertThat(quantity(item)).isEqualTo(new BigDecimal("1.00")));

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(quantity(item)).isEqualTo(new BigDecimal("2.00"));
        assertThat(revision(o.list())).isEqualTo(revision + 1);
    }

    /**
     * BR-09 lost update: another delta (the holder, +1: 1.00 → 2.00, revision + 1) commits while this +1 waits.
     * Under the list lock this request reads the items after the commit → 3.00; without it, it would compute
     * 2.00 from the old read and write it after the holder (PostgreSQL Read Committed).
     */
    @Test
    void br09_concurrentDeltaCommittedWhileWaiting_bothCount_3() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");
        long revision = revision(o.list());

        MvcResult result = againstHolder(o, delta(o, item, "1"), true, holder -> {
            holder.execute("update items set quantity = quantity + 1 where id = ?", item);
            holder.execute("update week_lists set revision = revision + 1 where id = ?", o.list());
        });

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JSONAssert.assertEquals(itemJson(item), body(result), true);
        assertThat(body(result)).contains("\"quantity\":3.00,");
        assertThat(quantity(item)).isEqualTo(new BigDecimal("3.00"));
        assertThat(revision(o.list())).isEqualTo(revision + 2);
    }

    /** BR-12 race: the weekly close (the holder) archives the list and starts a new one → 409, nothing written. */
    @Test
    void br12_listArchivedWhileWaiting_409_quantityUnchanged() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");
        long revision = revision(o.list());
        Timestamp closedAt = Timestamp.from(DEFAULT_NOW.plusSeconds(60));
        Timestamp closesAt = Timestamp.from(DEFAULT_NOW.plusSeconds(60 + 7 * 86400));

        MvcResult result = againstHolder(o, delta(o, item, "1"), true, holder -> {
            holder.execute("update week_lists set status = 'ARCHIVED', closed_at = ? where id = ?", closedAt, o.list());
            holder.execute("insert into week_lists (group_id, status, started_at, closes_at) values (?, 'ACTIVE', ?, ?)",
                    o.group(), closedAt, closesAt);
        });

        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        JSONAssert.assertEquals(LIST_ARCHIVED, body(result), true);
        assertThat(quantity(item)).isEqualTo(new BigDecimal("1.00"));
        assertThat(revision(o.list())).isEqualTo(revision);
        assertThat(activeListId(o.group())).isNotEqualTo(o.list());
    }

    /**
     * The item delete of step 1e-3 (the holder takes the list lock first, as that delete will) commits while
     * the delta waits: the items are read after the lock and do not contain it → 404, not a 500; the request
     * writes nothing.
     */
    @Test
    void br01_itemDeletedWhileWaiting_404_nothingWritten() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");

        MvcResult result = againstHolder(o, delta(o, item, "1"), true, holder ->
                holder.execute("delete from items where id = ?", item));
        long revisionAfterHolder = revision(o.list());

        assertThat(result.getResponse().getStatus()).isEqualTo(404);
        JSONAssert.assertEquals(NOT_FOUND, body(result), true);
        assertThat(count("select count(*) from items where id = ?", item)).isZero();
        assertThat(revision(o.list())).isEqualTo(revisionAfterHolder).isEqualTo(1);
    }

    /** BR-03: the only member leaves while the delta waits, so the group is deleted with its lists → 404. */
    @Test
    void br03_groupDeletedWhileWaiting_404() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");

        MvcResult result = againstHolder(o, delta(o, item, "1"), true, holder ->
                holder.execute("delete from groups where id = ?", o.group()));

        assertThat(result.getResponse().getStatus()).isEqualTo(404);
        JSONAssert.assertEquals(NOT_FOUND, body(result), true);
        assertThat(count("select count(*) from items where id = ?", item)).isZero();
    }

    /** BR-01: a non-member's locking statement returns no row and does not wait → 404 for both operations. */
    @Test
    void br01_nonMember_doesNotWaitForTheListLock_404() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");
        TestUser outsider = newUser("Outsider");
        try (LockHolder holder = holder()) {
            holder.execute(LOCK_LIST, o.list());

            MvcResult delta = result(submit(
                    changeQuantityRequest(outsider, o.group(), o.list(), item, deltaJson("1"))));
            MvcResult bought = result(submit(
                    setStatusRequest(outsider, o.group(), o.list(), item, statusJson("BOUGHT"))));

            assertThat(delta.getResponse().getStatus()).isEqualTo(404);
            JSONAssert.assertEquals(NOT_FOUND, body(delta), true);
            assertThat(bought.getResponse().getStatus()).isEqualTo(404);
            JSONAssert.assertEquals(NOT_FOUND, body(bought), true);
            assertThat(holder.isOpen()).isTrue();
        }
        assertThat(quantity(item)).isEqualTo(new BigDecimal("1.00"));
    }

    /**
     * Two "bought" at the same moment: the holder (Dad) marks the item BOUGHT and commits while Mom's PUT
     * BOUGHT waits. Mom's request sees BOUGHT after the lock → 200 with Dad as the buyer, no write: the item
     * row keeps the holder's xmin and the revision stays the holder's.
     */
    @Test
    void adr008_boughtCommittedWhileWaiting_200_firstBuyerStays_noWrite() throws Exception {
        Owner o = owner("Mom");
        TestUser dad = newUser("Dad");
        addMember(o.group(), dad, Role.MEMBER, DEFAULT_NOW);
        long item = addedItem(o, "milk");
        long revision = revision(o.list());
        Timestamp at = Timestamp.from(DEFAULT_NOW.plusSeconds(30));
        String[] holderXmin = new String[1];
        CLOCK.set(DEFAULT_NOW.plusSeconds(90));

        MvcResult result = againstHolder(o, setStatusRequest(o.user(), o.group(), o.list(), item, statusJson("BOUGHT")),
                true, holder -> {
                    holder.execute("""
                            update items set status = 'BOUGHT', bought_by = ?, bought_by_name = 'Dad', bought_at = ?,
                                             updated_at = ?
                            where id = ?
                            """, dad.id(), at, at, item);
                    holder.execute("update week_lists set revision = revision + 1 where id = ?", o.list());
                    holderXmin[0] = holder.queryString("select xmin::text from items where id = ?", item);
                });

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JSONAssert.assertEquals(itemJson(item), body(result), true);
        assertThat(jdbc.queryForObject("select bought_by from items where id = ?", Long.class, item))
                .isEqualTo(dad.id());
        assertThat(xmin("items", item)).isEqualTo(holderXmin[0]);
        assertThat(xmin("week_lists", o.list())).isEqualTo(holderXmin[0]);
        assertThat(revision(o.list())).isEqualTo(revision + 1);
    }
}
