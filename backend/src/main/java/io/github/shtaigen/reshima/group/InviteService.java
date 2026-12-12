package io.github.shtaigen.reshima.group;

import io.github.shtaigen.reshima.common.error.ForbiddenException;
import io.github.shtaigen.reshima.common.error.NotFoundException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Invites (ADR-007; FR-06, FR-07; BR-01, BR-02, BR-15). An invite code is never logged and never put into
 * an exception (ADR-005).
 */
@Service
public class InviteService {

    /** ADR-007: 168 hours, not calendar days in the group's time zone. */
    static final Duration LIFETIME = Duration.ofDays(7);
    /** ADR-007: then 500 (the catch-all). */
    static final int MAX_ATTEMPTS = 3;

    private final InviteRepository invites;
    private final MembershipRepository memberships;
    private final GroupRepository groups;
    private final GroupLock groupLock;
    private final InviteCodeGenerator codes;
    private final Clock clock;

    InviteService(InviteRepository invites, MembershipRepository memberships, GroupRepository groups,
                  GroupLock groupLock, InviteCodeGenerator codes, Clock clock) {
        this.invites = invites;
        this.memberships = memberships;
        this.groups = groups;
        this.groupLock = groupLock;
        this.codes = codes;
        this.clock = clock;
    }

    /** FR-06: steps 1 and 2 of ADR-007, ADMIN only, then the insert with at most 3 codes. */
    @Transactional
    public InviteResponse create(long caller, long groupId) {
        requireAdmin(groupLock.lockAndReadCallerRole(groupId, caller));
        Instant now = now();
        Instant expiresAt = now.plus(LIFETIME);
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            String code = codes.next();
            Optional<Long> id = invites.insertIfCodeFree(groupId, code, caller, now, expiresAt);
            if (id.isPresent()) {
                return new InviteResponse(id.get(), code, now, expiresAt);
            }
        }
        throw new IllegalStateException("No free invite code after " + MAX_ATTEMPTS + " attempts");
    }

    /** FR-06: the caller's role read in the group (no row → 404, MEMBER → 403), then the usable invites. */
    @Transactional(readOnly = true)
    public List<InviteResponse> list(long caller, long groupId) {
        String role = memberships.findCallerRole(groupId, caller).orElseThrow(NotFoundException::new);
        requireAdmin(Role.valueOf(role));
        return invites.findUsable(groupId, now());
    }

    /** FR-06: steps 1 and 2, ADMIN only, the invite in this group (404), then {@code revoked_at} once. */
    @Transactional
    public void revoke(long caller, long groupId, long inviteId) {
        requireAdmin(groupLock.lockAndReadCallerRole(groupId, caller));
        Invite invite = invites.findInGroup(inviteId, groupId).orElseThrow(NotFoundException::new);
        invite.revoke(now());
    }

    /** FR-07: the four steps of ADR-007 in one transaction. */
    @Transactional
    public GroupResponse join(long caller, @Nullable String rawCode) {
        String code = InviteCode.normalize(rawCode).orElseThrow(NotFoundException::new);
        long groupId = invites.lockGroupThroughInvite(code).orElseThrow(NotFoundException::new); // step 1
        Instant now = now();
        if (invites.findUsableByCode(code, now).isEmpty()) {                                     // step 2
            throw new NotFoundException();
        }
        if (memberships.findCallerRole(groupId, caller).isEmpty()) {                             // step 3
            memberships.save(new Membership(groupId, caller, Role.MEMBER, now));                 // step 4
        }
        return groups.findForCaller(groupId, caller).orElseThrow().toResponse();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static void requireAdmin(Role role) {
        if (role != Role.ADMIN) {
            throw new ForbiddenException();
        }
    }
}
