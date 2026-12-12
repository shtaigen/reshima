package io.github.shtaigen.reshima.group;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;

/**
 * Row of {@code groups} (V1). The settings {@code PUT} (FR-11) changes the name and the schedule.
 * {@code version} is mapped as a plain column and stays unused: no {@code @Version}, not in the API; two ADMINs
 * saving at the same moment → the second waits for the group lock and overwrites the first (last write wins,
 * ADR-007 "Group settings"). Hibernate writes it back unchanged (0) with every {@code update groups}.
 */
@Entity
@Table(name = "groups")
class Group {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "name", nullable = false, length = 50)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "close_day_of_week", nullable = false, length = 9)
    private DayOfWeek closeDayOfWeek;

    @Column(name = "close_local_time", nullable = false)
    private LocalTime closeLocalTime;

    @Column(name = "time_zone", nullable = false, length = 64)
    private String timeZone;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "version", nullable = false)
    private long version;

    protected Group() {
    }

    Group(String name, DayOfWeek closeDayOfWeek, LocalTime closeLocalTime, String timeZone, Instant createdAt) {
        this.name = name;
        this.closeDayOfWeek = closeDayOfWeek;
        this.closeLocalTime = closeLocalTime;
        this.timeZone = timeZone;
        this.createdAt = createdAt;
    }

    Long getId() {
        return id;
    }

    String getName() {
        return name;
    }

    DayOfWeek getCloseDayOfWeek() {
        return closeDayOfWeek;
    }

    LocalTime getCloseLocalTime() {
        return closeLocalTime;
    }

    String getTimeZone() {
        return timeZone;
    }

    /** ADR-007 "Group settings" step 4: all four values equal to the stored ones (the name already stripped). */
    boolean hasSettings(String name, DayOfWeek closeDayOfWeek, LocalTime closeLocalTime, String timeZone) {
        return this.name.equals(name) && this.closeDayOfWeek == closeDayOfWeek
                && this.closeLocalTime.equals(closeLocalTime) && this.timeZone.equals(timeZone);
    }

    /** Step 5: sets the fields that differ; Hibernate writes one {@code update groups} at commit. */
    void changeSettings(String name, DayOfWeek closeDayOfWeek, LocalTime closeLocalTime, String timeZone) {
        if (!this.name.equals(name)) {
            this.name = name;
        }
        if (this.closeDayOfWeek != closeDayOfWeek) {
            this.closeDayOfWeek = closeDayOfWeek;
        }
        if (!this.closeLocalTime.equals(closeLocalTime)) {
            this.closeLocalTime = closeLocalTime;
        }
        if (!this.timeZone.equals(timeZone)) {
            this.timeZone = timeZone;
        }
    }
}
