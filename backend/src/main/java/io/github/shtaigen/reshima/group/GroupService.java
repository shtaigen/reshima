package io.github.shtaigen.reshima.group;

import io.github.shtaigen.reshima.common.error.ConflictCode;
import io.github.shtaigen.reshima.common.error.ConflictException;
import io.github.shtaigen.reshima.common.error.ForbiddenException;
import io.github.shtaigen.reshima.common.error.InvalidFieldException;
import io.github.shtaigen.reshima.common.error.NotFoundException;
import io.github.shtaigen.reshima.list.WeekList;
import io.github.shtaigen.reshima.list.WeekListRepository;
import io.github.shtaigen.reshima.list.WeeklyClose;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Groups and members (ADR-007; FR-04, FR-05, FR-08, FR-09, FR-10; BR-01, BR-02, BR-03, BR-10, BR-16). */
@Service
public class GroupService {

    /** BR-10 defaults. The only place they are defined (ADR-003: no database defaults). */
    static final DayOfWeek DEFAULT_CLOSE_DAY = DayOfWeek.SATURDAY;
    static final LocalTime DEFAULT_CLOSE_TIME = LocalTime.of(22, 0);
    static final String DEFAULT_TIME_ZONE = "Asia/Jerusalem";

    private final GroupRepository groups;
    private final MembershipRepository memberships;
    private final WeekListRepository weekLists;
    private final Clock clock;

    GroupService(GroupRepository groups, MembershipRepository memberships, WeekListRepository weekLists,
                 Clock clock) {
        this.groups = groups;
        this.memberships = memberships;
        this.weekLists = weekLists;
        this.clock = clock;
    }

    /**
     * FR-04 in one transaction: the group with the default schedule, the caller's ADMIN membership and the
     * first ACTIVE list (LS-01) with {@code started_at} = now and {@code closes_at} = the next schedule moment.
     */
    @Transactional
    public GroupResponse create(long caller, @Nullable String rawName) {
        String name = GroupName.normalize(rawName);
        GroupName.violation(name).ifPresent(message -> {
            throw new InvalidFieldException("name", message);
        });
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Group group = groups.save(new Group(name, DEFAULT_CLOSE_DAY, DEFAULT_CLOSE_TIME, DEFAULT_TIME_ZONE, now));
        memberships.save(new Membership(group.getId(), caller, Role.ADMIN, now));
        Instant closesAt = WeeklyClose.nextClosesAt(now, DEFAULT_CLOSE_DAY, DEFAULT_CLOSE_TIME,
                ZoneId.of(DEFAULT_TIME_ZONE));
        weekLists.save(WeekList.active(group.getId(), now, closesAt));
        return new GroupResponse(group.getId(), group.getName(), Role.ADMIN);
    }

    /** FR-05. */
    @Transactional(readOnly = true)
    public List<GroupResponse> listOfCaller(long caller) {
        return groups.findAllOfCaller(caller);
    }

    /** One group of the caller; 404 for a non-member and for a missing group alike (BR-01). */
    @Transactional(readOnly = true)
    public GroupResponse get(long caller, long groupId) {
        return groups.findForCaller(groupId, caller).orElseThrow(NotFoundException::new);
    }

    /** FR-08; 404 for a non-member and for a missing group alike (BR-01). */
    @Transactional(readOnly = true)
    public List<MemberResponse> members(long caller, long groupId) {
        List<MemberResponse> members = memberships.findMembersForCaller(groupId, caller);
        if (members.isEmpty()) {
            throw new NotFoundException();
        }
        return members;
    }

    /** FR-09: {@code PUT .../members/{userId}/role}, the seven steps of ADR-007. */
    @Transactional
    public MemberResponse changeRole(long caller, long groupId, long targetUserId, Role newRole) {
        Role callerRole = lockGroupAndReadCallerRole(groupId, caller);                // steps 1, 2
        if (callerRole != Role.ADMIN) {                                               // step 3
            throw new ForbiddenException();
        }
        Membership target = memberships.findByGroupIdAndUserId(groupId, targetUserId) // step 4
                .orElseThrow(NotFoundException::new);
        if (target.getRole() != newRole) {                                            // step 5
            if (target.getRole() == Role.ADMIN && isOnlyAdmin(groupId)) {            // step 6
                throw new ConflictException(ConflictCode.LAST_ADMIN);
            }
            target.setRole(newRole);                                                  // step 7
        }
        return memberships.findMember(groupId, targetUserId).orElseThrow();
    }

    /** FR-10: {@code DELETE .../members/{userId}}, remove a member or leave; the seven steps of ADR-007. */
    @Transactional
    public void removeMember(long caller, long groupId, long targetUserId) {
        Role callerRole = lockGroupAndReadCallerRole(groupId, caller);                // steps 1, 2
        boolean leaving = targetUserId == caller;
        if (!leaving && callerRole != Role.ADMIN) {                                   // step 3
            throw new ForbiddenException();
        }
        Membership target = memberships.findByGroupIdAndUserId(groupId, targetUserId) // step 4
                .orElseThrow(NotFoundException::new);
        if (target.getRole() == Role.ADMIN && isOnlyAdmin(groupId)) {                // step 6 (step 5 is PUT only)
            if (leaving && memberships.countByGroupId(groupId) == 1) {
                groups.deleteGroup(groupId);                                          // BR-03: the only member leaves
                return;
            }
            throw new ConflictException(ConflictCode.LAST_ADMIN);
        }
        memberships.delete(target);                                                   // step 7
    }

    /**
     * Step 1 locks the group row through the caller's membership (no row → 404). Step 2 reads the caller's
     * role again in a new statement (no row → 404): the role step 1 returned is as of its own start and can
     * be stale after waiting for the lock (ADR-007).
     */
    private Role lockGroupAndReadCallerRole(long groupId, long caller) {
        if (memberships.lockGroupThroughMembership(groupId, caller).isEmpty()) {
            throw new NotFoundException();
        }
        String role = memberships.findCallerRole(groupId, caller).orElseThrow(NotFoundException::new);
        return Role.valueOf(role);
    }

    private boolean isOnlyAdmin(long groupId) {
        return memberships.countByGroupIdAndRole(groupId, Role.ADMIN) == 1;
    }
}
