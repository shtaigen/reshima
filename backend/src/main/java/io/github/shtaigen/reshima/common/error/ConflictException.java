package io.github.shtaigen.reshima.common.error;

import java.util.Map;

/**
 * 409 with the extension member {@code code} and the {@code detail} of its reason (ADR-005). Not logged.
 * {@code members} are further extension members decided in an ADR (so far only {@code duplicate} of
 * {@link ConflictCode#DUPLICATE}); their values are response DTOs, never entities.
 */
public final class ConflictException extends ApiException {

    private final ConflictCode code;
    private final Map<String, Object> members;

    public ConflictException(ConflictCode code) {
        this(code, Map.of());
    }

    public ConflictException(ConflictCode code, Map<String, Object> members) {
        this.code = code;
        this.members = Map.copyOf(members);
    }

    public ConflictCode code() {
        return code;
    }

    public Map<String, Object> members() {
        return members;
    }
}
