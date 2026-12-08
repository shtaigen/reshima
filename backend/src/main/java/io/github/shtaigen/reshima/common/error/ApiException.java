package io.github.shtaigen.reshima.common.error;

/**
 * An error a service reports to the client. {@link ApiExceptionHandler} turns it into the fixed Problem
 * Details body of ADR-005. It has no message and no stack trace: nothing from it reaches a response or a
 * log.
 */
public abstract sealed class ApiException extends RuntimeException
        permits NotFoundException, ForbiddenException, ConflictException, BadRequestException, InvalidFieldException {

    protected ApiException() {
        super(null, null, false, false);
    }
}
