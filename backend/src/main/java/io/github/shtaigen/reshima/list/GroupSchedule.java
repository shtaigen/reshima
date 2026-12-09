package io.github.shtaigen.reshima.list;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.DayOfWeek;
import java.time.LocalTime;
import org.hibernate.annotations.Immutable;

/**
 * The weekly schedule of a group (BR-10): a read-only view of three columns of {@code groups} (V1), so that
 * {@code list/} reads the schedule without depending on {@code group/}'s package-private classes (ADR-004).
 * Loaded only by {@link GroupScheduleRepository#lockById}, the group lock of the weekly close (ADR-011).
 * {@code @Immutable}: Hibernate never writes it.
 */
@Entity
@Immutable
@Table(name = "groups")
class GroupSchedule {

    @Id
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "close_day_of_week", nullable = false, length = 9)
    private DayOfWeek closeDayOfWeek;

    @Column(name = "close_local_time", nullable = false)
    private LocalTime closeLocalTime;

    @Column(name = "time_zone", nullable = false, length = 64)
    private String timeZone;

    protected GroupSchedule() {
    }

    DayOfWeek getCloseDayOfWeek() {
        return closeDayOfWeek;
    }

    LocalTime getCloseLocalTime() {
        return closeLocalTime;
    }

    /** The IANA zone as stored; checked with {@code ZoneId.of} where it is used (ADR-003). */
    String getTimeZone() {
        return timeZone;
    }
}
