package io.github.shtaigen.reshima.list;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Week list queries. Every read of a list joins the caller's membership in the SQL itself (BR-01, ADR-007):
 * native SQL on {@code memberships}, so {@code list/} does not depend on {@code group/} (ADR-004). The weekly
 * close job (ADR-011) has no caller: its two queries are the only ones without membership.
 */
public interface WeekListRepository extends JpaRepository<WeekList, Long> {

    /**
     * Add step 1 (ADR-007): locks the list row through the caller's membership. A literal {@code for update},
     * not {@code @Lock(PESSIMISTIC_WRITE)} (which is {@code for no key update} on PostgreSQL). Under Read
     * Committed a statement that waited returns the latest committed version of the locked row, so a list
     * archived meanwhile comes back ARCHIVED, and a list deleted meanwhile (group deleted) gives no row. A
     * non-member gets no row and locks nothing. The items are not read here: they load lazily, in a new
     * statement after the lock.
     */
    @Query(value = """
            select l.* from week_lists l
            join memberships m on m.group_id = l.group_id and m.user_id = :caller
            where l.id = :listId and l.group_id = :groupId
            for update of l
            """, nativeQuery = true)
    Optional<WeekList> lockForCaller(@Param("listId") long listId, @Param("groupId") long groupId,
                                     @Param("caller") long caller);

    /**
     * Edit and delete step 2 (ADR-007): the caller's role read again in a new statement, after
     * {@link #lockForCaller}. Under Read Committed the locking statement rechecks only the locked row {@code l}
     * at its latest version (EvalPlanQual) and keeps the joined {@code memberships} row as of its own start, so a
     * demotion or removal committed while it waited is seen only here. Native, so the persistence context cannot
     * answer it; the role as stored ({@code ADMIN} or {@code MEMBER}, V1 {@code ck_memberships_role}), as a
     * string because {@code list/} does not depend on {@code group/} (ADR-004). Empty means 404.
     */
    @Query(value = "select m.role from memberships m where m.group_id = :groupId and m.user_id = :caller",
            nativeQuery = true)
    Optional<String> findCallerRole(@Param("groupId") long groupId, @Param("caller") long caller);

    /**
     * Close job candidates (ADR-011): the groups whose ACTIVE list is due, without a lock (index
     * {@code ix_week_lists_active_closes_at}). Each group is then closed in its own transaction, which locks and
     * checks again ({@link #lockDue}).
     */
    @Query(value = """
            select l.group_id from week_lists l
            where l.status = 'ACTIVE' and l.closes_at <= :now
            order by l.closes_at, l.id
            """, nativeQuery = true)
    List<Long> findDueGroupIds(@Param("now") Instant now);

    /**
     * Close step 2 (ADR-011): locks the group's ACTIVE list if it is due, with the same literal row lock as
     * {@link #lockForCaller} (ADR-007, ADR-008). After a wait PostgreSQL rechecks the condition on the latest
     * version of the row (EvalPlanQual): a list archived meanwhile, or one not due, gives no row. This is the
     * idempotency check.
     */
    @Query(value = """
            select l.* from week_lists l
            where l.group_id = :groupId and l.status = 'ACTIVE' and l.closes_at <= :now
            for update of l
            """, nativeQuery = true)
    Optional<WeekList> lockDue(@Param("groupId") long groupId, @Param("now") Instant now);

    /**
     * History, list of weeks, step 2 (ADR-007 History API, FR-18, BR-11, NFR-05): the group's ARCHIVED lists,
     * joined with the caller's membership (BR-01), newest first; {@code not_bought_count} is a correlated
     * subquery, so the items are never loaded. Step 1 ({@link #findCallerRole}) tells a member without archived
     * weeks (empty) from a non-member (404). Mapped by {@code ArchivedListRow} on {@link WeekList}.
     */
    @NativeQuery(value = """
            select l.id, l.started_at, l.closes_at, l.closed_at,
                   (select count(*) from items i where i.list_id = l.id and i.status = 'NEEDED') as not_bought_count
            from week_lists l
            join memberships m on m.group_id = l.group_id and m.user_id = :caller
            where l.group_id = :groupId and l.status = 'ARCHIVED'
            order by l.closes_at desc, l.id desc
            """, sqlResultSetMapping = "ArchivedListRow")
    List<ArchivedListRow> findArchivedWeeksForCaller(@Param("groupId") long groupId, @Param("caller") long caller);

    /**
     * History, one week, step 1 (ADR-007 History API): an ARCHIVED list of the group, joined with the caller's
     * membership (BR-01). The ACTIVE list, a missing id, another group's list and a non-member give no row (404).
     * No lock; the items load lazily in a new statement.
     */
    @Query(value = """
            select l.* from week_lists l
            join memberships m on m.group_id = l.group_id and m.user_id = :caller
            where l.id = :listId and l.group_id = :groupId and l.status = 'ARCHIVED'
            """, nativeQuery = true)
    Optional<WeekList> findArchivedForCaller(@Param("listId") long listId, @Param("groupId") long groupId,
                                             @Param("caller") long caller);

    /** View (ADR-007): the group's ACTIVE list, joined with the caller's membership; empty means 404. */
    @Query(value = """
            select l.* from week_lists l
            join memberships m on m.group_id = l.group_id and m.user_id = :caller
            where l.group_id = :groupId and l.status = 'ACTIVE'
            """, nativeQuery = true)
    Optional<WeekList> findActiveForCaller(@Param("groupId") long groupId, @Param("caller") long caller);
}
