package io.github.shtaigen.reshima.list;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Week list queries. Every read of a list joins the caller's membership in the SQL itself (BR-01, ADR-007):
 * native SQL on {@code memberships}, so {@code list/} does not depend on {@code group/} (ADR-004).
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

    /** View (ADR-007): the group's ACTIVE list, joined with the caller's membership; empty means 404. */
    @Query(value = """
            select l.* from week_lists l
            join memberships m on m.group_id = l.group_id and m.user_id = :caller
            where l.group_id = :groupId and l.status = 'ACTIVE'
            """, nativeQuery = true)
    Optional<WeekList> findActiveForCaller(@Param("groupId") long groupId, @Param("caller") long caller);
}
