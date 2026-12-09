package io.github.shtaigen.reshima.list;

import org.jspecify.annotations.Nullable;

/**
 * {@code PUT .../items/{itemId}/status} body (ADR-007): the target status, constant names only. An unknown
 * status fails in Jackson; a missing or null one is rejected by the controller: both are 400 without
 * {@code errors}.
 */
public record ItemStatusRequest(@Nullable ItemStatus status) {
}
