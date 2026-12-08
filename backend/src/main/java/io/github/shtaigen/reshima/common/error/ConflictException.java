package io.github.shtaigen.reshima.common.error;

/** 409 with the extension member {@code code} and the {@code detail} of its reason (ADR-005). Not logged. */
public final class ConflictException extends ApiException {

    private final ConflictCode code;

    public ConflictException(ConflictCode code) {
        this.code = code;
    }

    public ConflictCode code() {
        return code;
    }
}
