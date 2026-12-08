package io.github.shtaigen.reshima.common.error;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;

/**
 * Failure handler of the bearer token filter (ADR-005).
 * <ul>
 *   <li>{@link AuthenticationServiceException}: the decoder threw a plain {@code JwtException}, which
 *       here means the JWK Set could not be fetched (network error, timeout, non-2xx, or the rate
 *       limit with no usable cached set, ADR-006): 503. Spring's default handler would rethrow it,
 *       and it would never reach the entry point or the advice.</li>
 *   <li>Anything else: the token is invalid; the entry point writes the 401.</li>
 * </ul>
 */
public final class ProblemDetailsAuthenticationFailureHandler implements AuthenticationFailureHandler {

    private static final Logger log = LoggerFactory.getLogger(ProblemDetailsAuthenticationFailureHandler.class);

    private final AuthenticationEntryPoint entryPoint;
    private final ProblemDetailsResponseWriter writer = new ProblemDetailsResponseWriter();

    public ProblemDetailsAuthenticationFailureHandler(AuthenticationEntryPoint entryPoint) {
        this.entryPoint = Objects.requireNonNull(entryPoint);
    }

    @Override
    public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response,
                                        AuthenticationException exception) throws IOException, ServletException {
        if (exception instanceof AuthenticationServiceException) {
            log.warn("503: JWK Set unavailable: {}", causeChain(exception));
            writer.write(response, HttpStatus.SERVICE_UNAVAILABLE);
            return;
        }
        entryPoint.commence(request, response, exception);
    }

    /** Exception classes and the innermost message (a Nimbus fetch error; it never contains the token). */
    private static String causeChain(Throwable exception) {
        StringBuilder chain = new StringBuilder();
        Throwable current = exception;
        Throwable innermost = exception;
        while (current != null) {
            if (!chain.isEmpty()) {
                chain.append(" <- ");
            }
            chain.append(current.getClass().getSimpleName());
            innermost = current;
            current = current.getCause();
        }
        return chain + ": " + innermost.getMessage();
    }
}
