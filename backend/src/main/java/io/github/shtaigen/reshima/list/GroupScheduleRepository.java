package io.github.shtaigen.reshima.list;

import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The group lock of the weekly close (ADR-011), in {@code list/} so that it does not depend on {@code group/}. */
interface GroupScheduleRepository extends Repository<GroupSchedule, Long> {

    /**
     * Close step 1 (ADR-011): locks the group row and reads its schedule in the same statement. A literal
     * {@code for update}, not {@code @Lock(PESSIMISTIC_WRITE)} ({@code for no key update} on PostgreSQL, which
     * would not block a foreign key's {@code FOR KEY SHARE}; ADR-007). A locking statement returns the latest
     * version of the row it locks, so the schedule is the one of the locked row. A group deleted meanwhile
     * gives no row.
     */
    @Query(value = """
            select g.id, g.close_day_of_week, g.close_local_time, g.time_zone from groups g
            where g.id = :groupId
            for update
            """, nativeQuery = true)
    Optional<GroupSchedule> lockById(@Param("groupId") long groupId);
}
