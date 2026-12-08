package io.github.shtaigen.reshima.group;

import io.github.shtaigen.reshima.common.error.NotFoundException;
import org.springframework.stereotype.Component;

/**
 * Steps 1 and 2 of ADR-007, shared by membership changes and by invite create and revoke. Runs inside the
 * caller's transaction.
 */
@Component
class GroupLock {

    private final MembershipRepository memberships;

    GroupLock(MembershipRepository memberships) {
        this.memberships = memberships;
    }

    /**
     * Step 1 locks the group row through the caller's membership (no row → 404). Step 2 reads the caller's
     * role again in a new statement (no row → 404): the role step 1 returned is as of its own start and can
     * be stale after waiting for the lock (ADR-007).
     */
    Role lockAndReadCallerRole(long groupId, long caller) {
        if (memberships.lockGroupThroughMembership(groupId, caller).isEmpty()) {
            throw new NotFoundException();
        }
        String role = memberships.findCallerRole(groupId, caller).orElseThrow(NotFoundException::new);
        return Role.valueOf(role);
    }
}
