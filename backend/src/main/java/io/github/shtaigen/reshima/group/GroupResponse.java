package io.github.shtaigen.reshima.group;

/** A group with the caller's role in it (ADR-007, FR-04, FR-05). */
public record GroupResponse(long id, String name, Role role) {
}
