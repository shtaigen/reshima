package io.github.shtaigen.reshima.group;

import org.jspecify.annotations.Nullable;

/**
 * {@code PUT .../members/{userId}/role} body (ADR-007). An unknown role fails in Jackson; a missing or null
 * one is rejected by the controller: both are 400 without {@code errors}.
 */
public record ChangeRoleRequest(@Nullable Role role) {
}
