package io.github.shtaigen.reshima.list;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Closes one group in one transaction (ADR-011 "Close job", FR-20, LS-02). A bean of its own, so that the
 * job's calls go through the transaction proxy (a call inside the same class would bypass it). Lock order:
 * group, then list, the same order as the group delete; item changes take only the list lock, role changes
 * and joins only the group lock (ADR-007), so there is no cycle.
 */
@Component
class WeekListCloser {

    private final GroupScheduleRepository groupSchedules;
    private final WeekListRepository weekLists;
    private final CloseProbe probe;

    WeekListCloser(GroupScheduleRepository groupSchedules, WeekListRepository weekLists, CloseProbe probe) {
        this.groupSchedules = groupSchedules;
        this.weekLists = weekLists;
        this.probe = probe;
    }

    /**
     * Steps 1 to 4 of ADR-011, in this order. {@code now} is the run's single instant, truncated to microseconds.
     * Any exception rolls the whole group back (an invalid {@code time_zone} included); the job logs it.
     */
    @Transactional
    public CloseResult close(long groupId, Instant now) {
        Optional<GroupSchedule> schedule = groupSchedules.lockById(groupId);          // step 1: the group lock
        if (schedule.isEmpty()) {
            return new CloseResult.Skipped(groupId, CloseResult.Reason.NO_GROUP);
        }
        Optional<WeekList> due = weekLists.lockDue(groupId, now);                      // step 2: the list lock
        if (due.isEmpty()) {
            return new CloseResult.Skipped(groupId, CloseResult.Reason.NOT_DUE);
        }
        probe.listLocked(groupId);
        WeekList old = due.get();
        old.archive(now);                                                              // step 3
        // Step 4. The flush writes the archive first: an IDENTITY insert runs at persist, before the dirty old
        // list would be flushed, and would break uq_week_lists_one_active_per_group (Hibernate ActionQueue).
        weekLists.flush();
        GroupSchedule s = schedule.get();
        Instant closesAt = WeeklyClose.nextClosesAt(now, s.getCloseDayOfWeek(), s.getCloseLocalTime(),
                ZoneId.of(s.getTimeZone()));
        WeekList next = weekLists.save(WeekList.active(groupId, now, closesAt));
        return new CloseResult.Closed(groupId, old.getId(), next.getId(), next.getClosesAt());
    }
}
