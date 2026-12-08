package io.github.shtaigen.reshima.common.error;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;

/**
 * 401 for a missing, malformed or invalid token (ADR-005). The body is the same for every reason and
 * the header is a plain {@code WWW-Authenticate: Bearer}, so the response does not say which check
 * failed (Spring's {@code BearerTokenAuthenticationEntryPoint} would put it in
 * {@code error_description}). The reason is logged at DEBUG; the token never is (NFR-02).
 */
public final class ProblemDetailsAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private static final Logger log = LoggerFactory.getLogger(ProblemDetailsAuthenticationEntryPoint.class);

    private final ProblemDetailsResponseWriter writer = new ProblemDetailsResponseWriter();

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException exception) throws IOException {
        if (log.isDebugEnabled()) {
            log.debug("401: {} ({})", exception.getClass().getSimpleName(), reason(exception));
        }
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        writer.write(response, HttpStatus.UNAUTHORIZED);
    }

    private static String reason(AuthenticationException exception) {
        if (exception instanceof OAuth2AuthenticationException oauth2) {
            return oauth2.getError().getDescription();
        }
        return "no bearer token";
    }
}
