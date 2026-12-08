package io.github.shtaigen.reshima.list;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * Row of {@code week_lists} (V1). Minimal for step 1c: only the first ACTIVE list of a new group (LS-01).
 * Items and the weekly close come in later steps (ADR-004, ADR-011).
 */
@Entity
@Table(name = "week_lists")
public class WeekList {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "group_id", nullable = false, updatable = false)
    private Long groupId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 8)
    private ListStatus status;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "closes_at", nullable = false)
    private Instant closesAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Column(name = "revision", nullable = false)
    private long revision;

    protected WeekList() {
    }

    /** A new ACTIVE list (LS-01); the instants are already truncated to microseconds (ADR-003). */
    public static WeekList active(long groupId, Instant startedAt, Instant closesAt) {
        WeekList list = new WeekList();
        list.groupId = groupId;
        list.status = ListStatus.ACTIVE;
        list.startedAt = startedAt;
        list.closesAt = closesAt;
        return list;
    }
}
