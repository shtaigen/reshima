package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.shtaigen.reshima.support.LockHolder;
import java.sql.Timestamp;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The list lock of the add (ADR-007 add step 1), tested deterministically: a holder transaction on its own
 * connection locks the list row ({@link LockHolder}); the add waits until PostgreSQL reports it blocked
 * ({@code pg_blocking_pids}); then the holder commits or rolls back. Every wait is bounded.
 */
class ListLockTest extends ListApiTest {

    static final String LOCK_LIST = "select id from week_lists where id = ? for update";
    static final String INSERT_NEEDED_MILK = """
            insert into items (list_id, name, name_normalized, quantity, unit, category, status,
                               added_by, added_by_name, created_at, updated_at, version)
            values (?, 'Milk', 'milk', 1, 'PCS', 'DAIRY_EGGS', 'NEEDED', ?, 'Mom', ?, ?, 0)
            """;

    /** The holder locks the list and runs {@code sql}; the add of "milk" waits; then the holder ends. */
    MvcResult addAgainstHolder(Owner o, boolean commit, String sql, Object... args) throws Exception {
        try (LockHolder holder = holder()) {
            holder.execute(LOCK_LIST, o.list());
            if (sql != null) {
                holder.execute(sql, args);
            }

            Future<MvcResult> request = submit(addItemRequest(o.user(), o.group(), o.list(), nameJson("milk")));
            awaitBlockedBy(holder);
            assertThat(request.isDone()).isFalse();
            assertThat(itemCount(o.list())).isZero();

            if (commit) {
                holder.commit();
            } else {
                holder.rollback();
            }
            return result(request);
        }
    }

    @Test
    void adr007_addWaitsForTheListLock_thenCompletes() throws Exception {
        Owner o = owner("Mom");

        MvcResult result = addAgainstHolder(o, false, null);

        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        assertThat(itemCount(o.list())).isEqualTo(1);
        assertThat(revision(o.list())).isEqualTo(1);
    }

    /**
     * BR-06 race: another add (the holder) of the same name commits while this add waits. This add reads the
     * items in a new statement after the lock, sees the holder's item → 409 DUPLICATE with it; one row.
     */
    @Test
    void br06_sameNameCommittedWhileWaiting_409DuplicateWithTheHoldersItem_oneRow() throws Exception {
        Owner o = owner("Mom");
        Timestamp now = Timestamp.from(DEFAULT_NOW);

        MvcResult result = addAgainstHolder(o, true, INSERT_NEEDED_MILK, o.list(), o.user().id(), now, now);

        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        long holders = jdbc.queryForObject("select id from items where list_id = ?", Long.class, o.list());
        JSONAssert.assertEquals(duplicateBody(itemJson(holders)), body(result), true);
        assertThat(itemCount(o.list())).isEqualTo(1);
        assertThat(revision(o.list())).isZero();
    }

    @Test
    void br06_sameNameRolledBackWhileWaiting_201() throws Exception {
        Owner o = owner("Mom");
        Timestamp now = Timestamp.from(DEFAULT_NOW);

        MvcResult result = addAgainstHolder(o, false, INSERT_NEEDED_MILK, o.list(), o.user().id(), now, now);

        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        assertThat(itemCount(o.list())).isEqualTo(1);
    }

    /**
     * BR-12 race: the weekly close (the holder) archives the list and starts a new one while the add waits.
     * The locking statement returns the latest version of the row (ARCHIVED) → 409 LIST_ARCHIVED; no item in
     * either list.
     */
    @Test
    void br12_listArchivedWhileWaiting_409ListArchived_noItemInEitherList() throws Exception {
        Owner o = owner("Mom");
        Timestamp closedAt = Timestamp.from(DEFAULT_NOW.plusSeconds(60));
        Timestamp closesAt = Timestamp.from(DEFAULT_NOW.plusSeconds(60 + 7 * 86400));

        MvcResult result;
        try (LockHolder holder = holder()) {
            holder.execute(LOCK_LIST, o.list());
            holder.execute("update week_lists set status = 'ARCHIVED', closed_at = ? where id = ?", closedAt, o.list());
            holder.execute("insert into week_lists (group_id, status, started_at, closes_at) values (?, 'ACTIVE', ?, ?)",
                    o.group(), closedAt, closesAt);

            Future<MvcResult> request = submit(addItemRequest(o.user(), o.group(), o.list(), nameJson("milk")));
            awaitBlockedBy(holder);
            assertThat(request.isDone()).isFalse();

            holder.commit();
            result = result(request);
        }

        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        JSONAssert.assertEquals(LIST_ARCHIVED, body(result), true);
        long newList = activeListId(o.group());
        assertThat(newList).isNotEqualTo(o.list());
        assertThat(itemCount(o.list())).isZero();
        assertThat(itemCount(newList)).isZero();
        assertThat(revision(o.list())).isZero();
    }

    /**
     * BR-03: the only member leaves while the add waits, so the group is deleted with its lists. The locking
     * statement skips the deleted row → 404, not a foreign key failure (500).
     */
    @Test
    void br03_groupDeletedWhileWaiting_404() throws Exception {
        Owner o = owner("Mom");

        MvcResult result = addAgainstHolder(o, true, "delete from groups where id = ?", o.group());

        assertThat(result.getResponse().getStatus()).isEqualTo(404);
        JSONAssert.assertEquals(NOT_FOUND, body(result), true);
        assertThat(count("select count(*) from week_lists where group_id = ?", o.group())).isZero();
        assertThat(itemCount(o.list())).isZero();
    }

    /** BR-01: a non-member's locking statement returns no row, locks nothing and does not wait → 404. */
    @Test
    void br01_nonMemberAdd_doesNotWaitForTheListLock_404() throws Exception {
        Owner o = owner("Mom");
        TestUser outsider = newUser("Outsider");
        try (LockHolder holder = holder()) {
            holder.execute(LOCK_LIST, o.list());

            MvcResult result = result(submit(addItemRequest(outsider, o.group(), o.list(), nameJson("milk"))));

            assertThat(result.getResponse().getStatus()).isEqualTo(404);
            JSONAssert.assertEquals(NOT_FOUND, body(result), true);
            assertThat(holder.isOpen()).isTrue();
        }
        assertThat(itemCount(o.list())).isZero();
    }
}
