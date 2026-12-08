package io.github.shtaigen.reshima.common.error;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Every error from Spring MVC as RFC 9457 Problem Details (ADR-005, NFR-03).
 * <ul>
 *   <li>Framework errors (unreadable JSON, a float for an integer, wrong types → 400; unknown path →
 *       404; wrong method → 405; wrong media type → 415) get the fixed body for their status. Spring's
 *       own {@code detail} is replaced, because it can contain an exception message or an input value.</li>
 *   <li>Bean validation → 400 with {@code errors[{field, message}]}, never the rejected value.</li>
 *   <li>{@link ApiException} from services → 400, 403, 404 or 409 as ADR-005 fixes them.</li>
 *   <li>Anything else → 500 with a fixed {@code detail}, logged at ERROR with the stack trace.</li>
 * </ul>
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    /** One entry of {@code errors}: the field (or parameter) and the constraint message. */
    public record FieldMessage(@Nullable String field, @Nullable String message) {
    }

    /**
     * Errors from services (ADR-005): 404 and 403 with their fixed bodies, 409 with {@code code} and the
     * text of its reason, 400 with or without one {@code errors} entry. Only 403 is logged (INFO), with a
     * fixed line: no ids, no input values (NFR-02).
     */
    @ExceptionHandler(ApiException.class)
    ResponseEntity<ProblemDetail> handleApi(ApiException ex) {
        ProblemDetail body = switch (ex) {
            case NotFoundException ignored -> Problems.forStatus(HttpStatus.NOT_FOUND);
            case ForbiddenException ignored -> {
                log.info("403: group role does not allow the operation");
                yield Problems.forStatus(HttpStatus.FORBIDDEN);
            }
            case ConflictException conflict -> Problems.conflict(conflict.code(), conflict.members());
            case BadRequestException ignored -> Problems.forStatus(HttpStatus.BAD_REQUEST);
            case InvalidFieldException invalid -> withErrors(HttpStatus.BAD_REQUEST,
                    List.of(new FieldMessage(invalid.field(), invalid.fixedMessage())));
        };
        return ResponseEntity.status(body.getStatus())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(body);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> handleUnexpected(Exception ex) {
        log.error("500: unhandled exception", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(Problems.forStatus(HttpStatus.INTERNAL_SERVER_ERROR));
    }

    @Override
    protected @Nullable ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldMessage> errors = new ArrayList<>();
        ex.getBindingResult().getAllErrors().forEach(error -> errors.add(new FieldMessage(
                error instanceof FieldError fieldError ? fieldError.getField() : null,
                error.getDefaultMessage())));
        return super.handleExceptionInternal(ex, withErrors(status, errors), headers, status, request);
    }

    @Override
    protected @Nullable ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (!status.is4xxClientError()) {
            // Return value validation failed: a bug on our side, not a bad request.
            return handleExceptionInternal(ex, null, headers, status, request);
        }
        List<FieldMessage> errors = new ArrayList<>();
        ex.getParameterValidationResults().forEach(result -> {
            if (result instanceof ParameterErrors parameterErrors) {
                parameterErrors.getFieldErrors().forEach(fieldError ->
                        errors.add(new FieldMessage(fieldError.getField(), fieldError.getDefaultMessage())));
            } else {
                String parameter = result.getMethodParameter().getParameterName();
                for (MessageSourceResolvable error : result.getResolvableErrors()) {
                    errors.add(new FieldMessage(parameter, error.getDefaultMessage()));
                }
            }
        });
        return super.handleExceptionInternal(ex, withErrors(status, errors), headers, status, request);
    }

    /** Spring logs a 405 at WARN ({@code PageNotFound}); ADR-005: handled 4xx are not logged. */
    @Override
    protected @Nullable ResponseEntity<Object> handleHttpRequestMethodNotSupported(
            HttpRequestMethodNotSupportedException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return handleExceptionInternal(ex, null, headers, status, request);
    }

    /** All other framework errors: the fixed body for the status, whatever Spring put in it. */
    @Override
    protected @Nullable ResponseEntity<Object> handleExceptionInternal(
            Exception ex, @Nullable Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        if (statusCode.is5xxServerError()) {
            log.error("{}: framework error", statusCode.value(), ex);
        }
        return super.handleExceptionInternal(ex, Problems.forStatus(statusCode), headers, statusCode, request);
    }

    private static ProblemDetail withErrors(HttpStatusCode status, List<FieldMessage> errors) {
        ProblemDetail problem = Problems.forStatus(status);
        problem.setProperty("errors", errors);
        return problem;
    }
}
