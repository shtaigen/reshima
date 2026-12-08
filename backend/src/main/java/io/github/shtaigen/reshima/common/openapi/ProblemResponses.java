package io.github.shtaigen.reshima.common.openapi;

/**
 * Constants for documenting 4xx responses in OpenAPI (NFR-08). springdoc does not add the responses of our
 * {@code @RestControllerAdvice} by itself (its handlers return {@code ResponseEntity} without
 * {@code @ResponseStatus}), so each operation lists its 4xx with {@code @ApiResponse}:
 * <pre>{@code
 * @ApiResponse(responseCode = "404", description = ProblemResponses.NOT_FOUND,
 *         content = @Content(mediaType = ProblemResponses.MEDIA_TYPE,
 *                 schema = @Schema(implementation = ProblemDetail.class)))
 * }</pre>
 */
public final class ProblemResponses {

    public static final String MEDIA_TYPE = "application/problem+json";

    public static final String BAD_REQUEST = "Invalid request: body, field or path value (Problem Details)";
    public static final String UNAUTHORIZED = "No valid Firebase ID token (Problem Details)";
    public static final String FORBIDDEN = "The caller's group role does not allow the operation (Problem Details)";
    public static final String NOT_FOUND = "Not found, or the caller is not a member of the group (Problem Details)";
    public static final String CONFLICT = "Conflict; the extension member `code` names the reason (Problem Details)";

    private ProblemResponses() {
    }
}
