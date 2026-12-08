package io.github.shtaigen.reshima.group;

import org.jspecify.annotations.Nullable;

/** {@code POST /api/groups} body (ADR-007). A missing or null name fails BR-16 like a blank one. */
public record CreateGroupRequest(@Nullable String name) {
}
