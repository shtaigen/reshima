package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import io.github.shtaigen.reshima.group.Role;
import io.github.shtaigen.reshima.support.LockHolder;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The list lock of the edit and the delete (ADR-007 edit and delete; ADR-008; BR-07, BR-09, BR-14), tested
 * deterministically: a holder transaction locks the list row ({@link LockHolder}) and makes a concurrent change;
 * the request waits until PostgreSQL reports it blocked ({@code pg_blocking_pids}); then the holder commits.
 * Every wait is bounded.
 */
class ItemEditLockTest extends ListApiTest {

    static final String LOCK_LIST = ListLockTest.LOCK_LIST;
    /** A role change or removal must not wait for the list lock (ADR-007 "Why no group lock"). */
    static final long NO_WAIT_SECONDS = 5;

    private ExecutorService other;

    @AfterEach
    void stopOther() {
        if (other != null) {
            other.shutdownNow();
        }
    }

    interface HolderWork {
        void run(LockHolder holder) throws Exception;
    }

    /** The holder locks the list and runs {@code work}; {@code request} waits; then the holder commits. */
    MvcResult againstHolder(long listId, MockHttpServletRequestBuilder request, HolderWork work) throws Exception {
        try (LockHolder holder = holder()) {
            holder.execute(LOCK_LIST, listId);
            work.run(holder);

            Future<MvcResult> pending = submit(request);
            awaitBlockedBy(holder);
            assertThat(pending.isDone()).isFalse();

            holder.commit();
            return result(pending);
        }
    }

    MockHttpServletRequestBuilder editOf(Owner o, long item, String json) {
        return editRequest(o.user(), o.group(), o.list(), item, json);
    }

    MockHttpServletRequestBuilder deleteOf(Owner o, long item) {
        return deleteRequest(o.user(), o.group(), o.list(), item);
    }

    /**
     * BR-09: a delta (the holder, +1: 1.00 → 2.00) commits while the edit waits. Under the list lock the edit reads
     * the items after the commit and writes 2.00 with the new name; without it, Hibernate would write every column
     * from the stale state and lose the delta.
     */
    @Test
    void br09_editAfterADelta_200_keepsTheNewQuantity() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");
        long revision = revision(o.list());

        MvcResult result = againstHolder(o.list(), editOf(o, item, editJson("Oat milk", "L", "DAIRY_EGGS", null, 0)),
                holder -> {
                    holder.execute("update items set quantity = quantity + 1 where id = ?", item);
                    holder.execute("update week_lists set revision = revision + 1 where id = ?", o.list());
                });

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JSONAssert.assertEquals(itemJson(item), body(result), true);
        assertThat(body(result)).contains("\"quantity\":2.00,");
        assertThat(quantity(item)).isEqualTo(new BigDecimal("2.00"));
        assertThat(version(item)).isEqualTo(1);
        assertThat(itemRow(item).get("name")).isEqualTo("Oat milk");
        assertThat(revision(o.list())).isEqualTo(revision + 2);
    }

    /**
     * BR-14: another edit (the holder: a new name, version + 1) commits while this edit with version 0 waits →
     * 409 {@code STALE_VERSION}; the holder's name stays and the item row keeps the holder's xmin.
     */
    @Test
    void br14_editAfterAnEdit_409_staleVersion_holdersNameStays() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");
        long revision = revision(o.list());
        String[] holderXmin = new String[1];

        MvcResult result = againstHolder(o.list(), editOf(o, item, editJson("Oat milk", "L", "DAIRY_EGGS", null, 0)),
                holder -> {
                    holder.execute("""
                            update items set name = 'Rice milk', name_normalized = 'rice milk', version = version + 1,
                                             updated_at = ?
                            where id = ?
                            """, Timestamp.from(DEFAULT_NOW.plusSeconds(30)), item);
                    holder.execute("update week_lists set revision = revision + 1 where id = ?", o.list());
                    holderXmin[0] = holder.queryString("select xmin::text from items where id = ?", item);
                });

        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        JSONAssert.assertEquals(STALE_VERSION, body(result), true);
        assertThat(itemRow(item).get("name")).isEqualTo("Rice milk");
        assertThat(version(item)).isEqualTo(1);
        assertThat(xmin("items", item)).isEqualTo(holderXmin[0]);
        assertThat(xmin("week_lists", o.list())).isEqualTo(holderXmin[0]);
        assertThat(revision(o.list())).isEqualTo(revision + 1);
    }

    /** A delete (the holder) commits while an edit, and then a delete, waits → 404 each, not a 500. */
    @Test
    void br01_editOrDeleteAfterADelete_404() throws Exception {
        for (boolean editRequest : new boolean[] {true, false}) {
            Owner o = owner("Mom");
            long item = addedItem(o, "milk");
            MockHttpServletRequestBuilder request = editRequest
                    ? editOf(o, item, editJson("Oat milk", "L", "DAIRY_EGGS", null, 0)) : deleteOf(o, item);

            MvcResult result = againstHolder(o.list(), request, holder -> {
                holder.execute("delete from items where id = ?", item);
                holder.execute("update week_lists set revision = revision + 1 where id = ?", o.list());
            });

            assertThat(result.getResponse().getStatus()).isEqualTo(404);
            JSONAssert.assertEquals(NOT_FOUND, body(result), true);
            assertThat(count("select count(*) from items where id = ?", item)).isZero();
            assertThat(revision(o.list())).isEqualTo(2);
        }
    }

    /** An edit (the holder) commits while the delete waits → 204; the row is gone. */
    @Test
    void it04_deleteAfterAnEdit_204() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");
        long revision = revision(o.list());

        MvcResult result = againstHolder(o.list(), deleteOf(o, item), holder -> {
            holder.execute("update items set name = 'Rice milk', version = version + 1 where id = ?", item);
            holder.execute("update week_lists set revision = revision + 1 where id = ?", o.list());
        });

        assertThat(result.getResponse().getStatus()).isEqualTo(204);
        assertThat(count("select count(*) from items where id = ?", item)).isZero();
        assertThat(revision(o.list())).isEqualTo(revision + 2);
    }

    // --- the role read again (ADR-007 edit and delete step 2) ---

    /** Mom (ADMIN, creator), Kid (MEMBER, the author of "milk"), Dad (ADMIN, not the author). */
    record Family(Owner mom, TestUser kid, TestUser dad, long item) {
    }

    Family family() throws Exception {
        Owner mom = owner("Mom");
        TestUser kid = newUser("Kid");
        TestUser dad = newUser("Dad");
        addMember(mom.group(), kid, Role.MEMBER, DEFAULT_NOW);
        addMember(mom.group(), dad, Role.ADMIN, DEFAULT_NOW);
        long item = addedItemBy(kid, mom.group(), mom.list(), "milk");
        return new Family(mom, kid, dad, item);
    }

    /**
     * Dad's (ADMIN, not the author) edit or delete waits for the holder, which locks the list and updates it (so
     * the lock statement takes the EvalPlanQual path when it gets the lock). Meanwhile Mom demotes or removes Dad
     * through the API: that call takes only the group lock and returns without waiting, while Dad's request is
     * still blocked by the holder alone. The holder commits; Dad's request reads his role again and gets
     * {@code expectedStatus}; the item is unchanged.
     */
    void roleChangeWhileWaiting(boolean editRequest, boolean removal, int expectedStatus, String expectedBody)
            throws Exception {
        Family f = family();
        Owner o = f.mom();
        Map<String, Object> row = itemRow(f.item());
        String itemXmin = xmin("items", f.item());
        long revision = revision(o.list());
        MockHttpServletRequestBuilder request = editRequest
                ? editRequest(f.dad(), o.group(), o.list(), f.item(), editJson("Oat milk", "L", "DAIRY_EGGS", null, 0))
                : deleteRequest(f.dad(), o.group(), o.list(), f.item());
        RequestBuilder change = removal
                ? bearer(delete("/api/groups/" + o.group() + "/members/" + f.dad().id()), o.user().token())
                : bearer(put("/api/groups/" + o.group() + "/members/" + f.dad().id() + "/role"), o.user().token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"MEMBER\"}");

        MvcResult result;
        try (LockHolder holder = holder()) {
            holder.execute(LOCK_LIST, o.list());
            holder.execute("update week_lists set revision = revision + 1 where id = ?", o.list());

            Future<MvcResult> pending = submit(request);
            awaitBlockedBy(holder);

            other = Executors.newSingleThreadExecutor();
            MvcResult changed = other.submit(() -> mvc.perform(change).andReturn())
                    .get(NO_WAIT_SECONDS, TimeUnit.SECONDS);
            assertThat(changed.getResponse().getStatus()).isEqualTo(removal ? 204 : 200);
            assertThat(count("select count(*) from memberships where group_id = ? and user_id = ? and role = 'ADMIN'",
                    o.group(), f.dad().id())).isZero();

            assertThat(pending.isDone()).isFalse();
            List<Integer> waiting = jdbc.queryForList(
                    "select pid from pg_stat_activity where ? = any(pg_blocking_pids(pid))", Integer.class, holder.pid());
            assertThat(waiting).hasSize(1);
            assertThat(jdbc.queryForObject("select pg_blocking_pids(?)::text", String.class, waiting.get(0)))
                    .isEqualTo("{" + holder.pid() + "}");

            holder.commit();
            result = result(pending);
        }

        // Soft: a broken step 2 shows both the wrong status and the written row in one report.
        boolean itemExists = count("select count(*) from items where id = ?", f.item()) == 1;
        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(result.getResponse().getStatus()).as("status").isEqualTo(expectedStatus);
        soft.assertThat(itemExists).as("item row exists").isTrue();
        if (itemExists) {
            soft.assertThat(itemRow(f.item())).as("item row").isEqualTo(row);
            soft.assertThat(xmin("items", f.item())).as("item xmin").isEqualTo(itemXmin);
        }
        soft.assertThat(revision(o.list())).as("revision").isEqualTo(revision + 1);
        soft.assertAll();
        JSONAssert.assertEquals(expectedBody, body(result), true);
    }

    @Test
    void br07_adminDemotedWhileEditWaits_403_itemUnchanged() throws Exception {
        roleChangeWhileWaiting(true, false, 403, FORBIDDEN);
    }

    @Test
    void br07_adminDemotedWhileDeleteWaits_403_itemStays() throws Exception {
        roleChangeWhileWaiting(false, false, 403, FORBIDDEN);
    }

    @Test
    void br01_adminRemovedWhileEditWaits_404_itemUnchanged() throws Exception {
        roleChangeWhileWaiting(true, true, 404, NOT_FOUND);
    }

    @Test
    void br01_adminRemovedWhileDeleteWaits_404_itemStays() throws Exception {
        roleChangeWhileWaiting(false, true, 404, NOT_FOUND);
    }

    // --- the weekly close and the group delete ---

    /** BR-12 race: the weekly close (the holder) archives the list and starts a new one → 409, nothing written. */
    @Test
    void br12_listArchivedWhileWaiting_409_nothingWritten() throws Exception {
        for (boolean editRequest : new boolean[] {true, false}) {
            Owner o = owner("Mom");
            long item = addedItem(o, "milk");
            Map<String, Object> row = itemRow(item);
            long revision = revision(o.list());
            Timestamp closedAt = Timestamp.from(DEFAULT_NOW.plusSeconds(60));
            Timestamp closesAt = Timestamp.from(DEFAULT_NOW.plusSeconds(60 + 7 * 86400));
            MockHttpServletRequestBuilder request = editRequest
                    ? editOf(o, item, editJson("Oat milk", "L", "DAIRY_EGGS", null, 0)) : deleteOf(o, item);

            MvcResult result = againstHolder(o.list(), request, holder -> {
                holder.execute("update week_lists set status = 'ARCHIVED', closed_at = ? where id = ?", closedAt, o.list());
                holder.execute("insert into week_lists (group_id, status, started_at, closes_at) values (?, 'ACTIVE', ?, ?)",
                        o.group(), closedAt, closesAt);
            });

            assertThat(result.getResponse().getStatus()).isEqualTo(409);
            JSONAssert.assertEquals(LIST_ARCHIVED, body(result), true);
            assertThat(itemRow(item)).isEqualTo(row);
            assertThat(revision(o.list())).isEqualTo(revision);
            assertThat(activeListId(o.group())).isNotEqualTo(o.list());
        }
    }

    /** BR-03: the only member leaves while the request waits, so the group is deleted with its lists → 404. */
    @Test
    void br03_groupDeletedWhileWaiting_404() throws Exception {
        for (boolean editRequest : new boolean[] {true, false}) {
            Owner o = owner("Mom");
            long item = addedItem(o, "milk");
            MockHttpServletRequestBuilder request = editRequest
                    ? editOf(o, item, editJson("Oat milk", "L", "DAIRY_EGGS", null, 0)) : deleteOf(o, item);

            MvcResult result = againstHolder(o.list(), request, holder ->
                    holder.execute("delete from groups where id = ?", o.group()));

            assertThat(result.getResponse().getStatus()).isEqualTo(404);
            JSONAssert.assertEquals(NOT_FOUND, body(result), true);
            assertThat(count("select count(*) from items where id = ?", item)).isZero();
        }
    }
}
