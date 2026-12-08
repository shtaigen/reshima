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
 * Row of {@code groups} (V1). {@code version} is mapped as a plain column: no operation edits a group in
 * step 1c (FR-11 comes later).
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
}
