package io.github.shtaigen.reshima.common.error;

/** 400 with the fixed body and without {@code errors}, like an unreadable or mistyped value (ADR-005). */
public final class BadRequestException extends ApiException {
}
