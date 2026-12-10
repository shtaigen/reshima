package io.github.shtaigen.reshima.list;

import java.time.Instant;

/**
 * One row of the weeks statement of ADR-007 History API, built by Hibernate from the
 * {@code ArchivedListRow} {@code @SqlResultSetMapping} on {@link WeekList}. The columns are typed there, so the
 * timestamps are read as {@code Instant} like the entity's fields. Boxed components: the constructor matches the
 * mapping's column types exactly. Never leaves the service; mapped by hand to {@link ArchivedListSummary}.
 */
record ArchivedListRow(Long id, Instant startedAt, Instant closesAt, Instant closedAt, Long notBoughtCount) {
}
