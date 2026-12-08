package io.github.shtaigen.reshima.common.error;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;

/** 403 from Spring Security as Problem Details, logged at INFO (ADR-005). */
public final class ProblemDetailsAccessDeniedHandler implements AccessDeniedHandler {

    private static final Logger log = LoggerFactory.getLogger(ProblemDetailsAccessDeniedHandler.class);

    private final ProblemDetailsResponseWriter writer = new ProblemDetailsResponseWriter();

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException exception) throws IOException {
        log.info("403: {} {}", request.getMethod(), request.getRequestURI());
        writer.write(response, HttpStatus.FORBIDDEN);
    }
}
