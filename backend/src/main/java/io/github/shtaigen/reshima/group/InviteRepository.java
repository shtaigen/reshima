package io.github.shtaigen.reshima.group;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Invite queries (ADR-007). Create, list and revoke run only after the caller's membership was checked in
 * SQL ({@link GroupLock}, {@link MembershipRepository#findCallerRole}); join takes the group only from the
 * invite.
 */
interface InviteRepository extends JpaRepository<Invite, Long> {

    /**
     * Create: one attempt with one code. No row returned means the code is taken; the service tries a new
     * code. Not a caught unique violation: that would abort the PostgreSQL transaction (ADR-007).
     * Without {@code @Modifying}: Spring Data runs it as a single-result query, so {@code returning id}
     * comes back and "no row" is {@code Optional.empty()}.
     */
    @Query(value = """
            insert into invites (group_id, code, created_by, created_at, expires_at)
            values (:groupId, :code, :createdBy, :createdAt, :expiresAt)
            on conflict (code) do nothing
            returning id
            """, nativeQuery = true)
    Optional<Long> insertIfCodeFree(@Param("groupId") long groupId, @Param("code") String code,
                                    @Param("createdBy") long createdBy, @Param("createdAt") Instant createdAt,
                                    @Param("expiresAt") Instant expiresAt);

    /** List: the group's usable invites, newest first (ADR-007). */
    @Query("""
            select new io.github.shtaigen.reshima.group.InviteResponse(i.id, i.code, i.createdAt, i.expiresAt)
            from Invite i
            where i.groupId = :groupId and i.revokedAt is null and i.expiresAt > :now
            order by i.createdAt desc, i.id desc
            """)
    List<InviteResponse> findUsable(@Param("groupId") long groupId, @Param("now") Instant now);

    /** Revoke: the invite, scoped to the group in the path (another group's invite → empty → 404). */
    @Query("select i from Invite i where i.id = :inviteId and i.groupId = :groupId")
    Optional<Invite> findInGroup(@Param("inviteId") long inviteId, @Param("groupId") long groupId);

    /**
     * Join step 1: locks the group row through the invite. A literal {@code for update}, for the reasons of
     * {@link MembershipRepository#lockGroupThroughMembership}. A group deleted while this waited is skipped
     * (Read Committed) → empty → 404. The invite row is as of this statement's start, so step 2 reads it
     * again.
     */
    @Query(value = """
            select i.group_id from invites i join groups g on g.id = i.group_id
            where i.code = :code
            for update of g
            """, nativeQuery = true)
    Optional<Long> lockGroupThroughInvite(@Param("code") String code);

    /** Join step 2: the invite read again in a new statement, after the lock; usable only (ADR-007). */
    @Query(value = """
            select i.id from invites i
            where i.code = :code and i.revoked_at is null and i.expires_at > :now
            """, nativeQuery = true)
    Optional<Long> findUsableByCode(@Param("code") String code, @Param("now") Instant now);
}
