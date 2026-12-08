package io.github.shtaigen.reshima.group;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Membership queries (ADR-007). The caller's membership is part of every query that reads group data. */
interface MembershipRepository extends JpaRepository<Membership, Long> {

    /**
     * Step 1 of a membership change: locks the group row through the caller's membership. A literal
     * {@code for update}, not {@code @Lock(PESSIMISTIC_WRITE)}: Hibernate emits {@code for no key update}
     * for that on PostgreSQL, which does not conflict with the {@code FOR KEY SHARE} of a foreign key check
     * (ADR-007). A non-member gets no row, so nothing is locked.
     *
     * @return the caller's role as of the start of this statement; it can be stale after waiting for the
     *         lock, so decisions use {@link #findCallerRole} (step 2)
     */
    @Query(value = """
            select m.role from memberships m join groups g on g.id = m.group_id
            where m.group_id = :groupId and m.user_id = :caller
            for update of g
            """, nativeQuery = true)
    Optional<String> lockGroupThroughMembership(@Param("groupId") long groupId, @Param("caller") long caller);

    /**
     * Step 2: the caller's role read again in a new statement, after the lock is held, so it sees every
     * change committed before the lock was granted (Read Committed, ADR-007). Native, so the persistence
     * context cannot answer it.
     */
    @Query(value = "select m.role from memberships m where m.group_id = :groupId and m.user_id = :caller",
            nativeQuery = true)
    Optional<String> findCallerRole(@Param("groupId") long groupId, @Param("caller") long caller);

    /** Step 4: the target, scoped to the group. */
    Optional<Membership> findByGroupIdAndUserId(long groupId, long userId);

    long countByGroupIdAndRole(long groupId, Role role);

    long countByGroupId(long groupId);

    /**
     * FR-08: the members, only if the caller is one of them ({@code exists}); empty means 404, because a
     * group always has a member. Order {@code joined_at, user_id} (ADR-007). No email.
     */
    @Query("""
            select new io.github.shtaigen.reshima.group.MemberResponse(u.id, u.displayName, m.role, m.joinedAt)
            from Membership m join User u on u.id = m.userId
            where m.groupId = :groupId
              and exists (select 1 from Membership c where c.groupId = :groupId and c.userId = :caller)
            order by m.joinedAt, m.userId
            """)
    List<MemberResponse> findMembersForCaller(@Param("groupId") long groupId, @Param("caller") long caller);

    /** One member, for the response of a role change; called only after steps 1 to 4 passed. */
    @Query("""
            select new io.github.shtaigen.reshima.group.MemberResponse(u.id, u.displayName, m.role, m.joinedAt)
            from Membership m join User u on u.id = m.userId
            where m.groupId = :groupId and m.userId = :userId
            """)
    Optional<MemberResponse> findMember(@Param("groupId") long groupId, @Param("userId") long userId);
}
