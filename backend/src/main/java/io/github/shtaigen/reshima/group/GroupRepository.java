package io.github.shtaigen.reshima.group;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Group queries. Every read of a group joins the caller's membership in the query (BR-01, ADR-007). */
interface GroupRepository extends JpaRepository<Group, Long> {

    /** FR-05: the caller's groups, selected from the caller's memberships; order {@code name, id} (NFR-05). */
    @Query("""
            select new io.github.shtaigen.reshima.group.GroupRow(g.id, g.name, m.role, g.closeDayOfWeek,
                g.closeLocalTime, g.timeZone)
            from Membership m join Group g on g.id = m.groupId
            where m.userId = :caller
            order by g.name, g.id
            """)
    List<GroupRow> findAllOfCaller(@Param("caller") long caller);

    /** One group, joined with the caller's membership: empty for a non-member and for a missing group. */
    @Query("""
            select new io.github.shtaigen.reshima.group.GroupRow(g.id, g.name, m.role, g.closeDayOfWeek,
                g.closeLocalTime, g.timeZone)
            from Group g join Membership m on m.groupId = g.id and m.userId = :caller
            where g.id = :groupId
            """)
    Optional<GroupRow> findForCaller(@Param("groupId") long groupId, @Param("caller") long caller);

    /**
     * Deletes the group in one statement; memberships, invites and lists (with their items) cascade
     * (ADR-003). Only after the caller's membership was checked under the group lock (ADR-007).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "delete from groups where id = :groupId", nativeQuery = true)
    int deleteGroup(@Param("groupId") long groupId);
}
