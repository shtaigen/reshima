package io.github.shtaigen.reshima.common.error;

import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

/**
 * Fixed {@code detail} texts (ADR-005). They never contain an exception message, an input value or a
 * token, and the 401 text does not say which check failed. A status without a text here gets no
 * {@code detail}; errors added later get their texts in their own step (ADR-005).
 */
public final class ProblemTexts {

    public static final String BAD_REQUEST = "The request is invalid.";
    public static final String UNAUTHORIZED = "Authentication is required.";
    public static final String FORBIDDEN = "Access is denied.";
    public static final String NOT_FOUND = "Not found.";
    public static final String METHOD_NOT_ALLOWED = "Method not allowed.";
    public static final String UNSUPPORTED_MEDIA_TYPE = "Unsupported media type.";
    public static final String INTERNAL_SERVER_ERROR = "An unexpected error occurred.";
    public static final String SERVICE_UNAVAILABLE = "Authentication is temporarily unavailable.";

    /** 409 {@code LAST_ADMIN} (BR-03, ADR-005). A 409 text is chosen by its reason, never by the status. */
    public static final String LAST_ADMIN = "A group must keep at least one admin.";
    /** 409 {@code DUPLICATE} (BR-06, ADR-005). */
    public static final String DUPLICATE = "An item with this name is already on the list.";
    /** 409 {@code LIST_ARCHIVED} (BR-12, ADR-005). */
    public static final String LIST_ARCHIVED = "This week's list is closed.";
    /** 409 {@code STALE_VERSION} (BR-14, ADR-005). */
    public static final String STALE_VERSION = "The item has changed since it was loaded.";

    private static final Map<Integer, String> BY_STATUS = Map.of(
            HttpStatus.BAD_REQUEST.value(), BAD_REQUEST,
            HttpStatus.UNAUTHORIZED.value(), UNAUTHORIZED,
            HttpStatus.FORBIDDEN.value(), FORBIDDEN,
            HttpStatus.NOT_FOUND.value(), NOT_FOUND,
            HttpStatus.METHOD_NOT_ALLOWED.value(), METHOD_NOT_ALLOWED,
            HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), UNSUPPORTED_MEDIA_TYPE,
            HttpStatus.INTERNAL_SERVER_ERROR.value(), INTERNAL_SERVER_ERROR,
            HttpStatus.SERVICE_UNAVAILABLE.value(), SERVICE_UNAVAILABLE);

    private ProblemTexts() {
    }

    static Optional<String> forStatus(HttpStatusCode status) {
        return Optional.ofNullable(BY_STATUS.get(status.value()));
    }

    /** The 409 {@code detail} of a reason (ADR-005). 409 has no text by status. */
    static String forConflict(ConflictCode code) {
        return switch (code) {
            case LAST_ADMIN -> LAST_ADMIN;
            case DUPLICATE -> DUPLICATE;
            case LIST_ARCHIVED -> LIST_ARCHIVED;
            case STALE_VERSION -> STALE_VERSION;
        };
    }
}
