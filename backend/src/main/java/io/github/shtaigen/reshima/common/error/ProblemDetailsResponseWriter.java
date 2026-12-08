package io.github.shtaigen.reshima.common.error;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.http.server.ServletServerHttpResponse;

/**
 * Writes Problem Details from the security filters, which run before Spring MVC and its advice.
 * Uses the same converter type as Spring MVC (it registers {@code ProblemDetailJacksonMixin}),
 * so the body has the same shape as the bodies from {@link ApiExceptionHandler}.
 */
final class ProblemDetailsResponseWriter {

    private final JacksonJsonHttpMessageConverter converter = new JacksonJsonHttpMessageConverter();

    void write(HttpServletResponse response, HttpStatusCode status) throws IOException {
        ProblemDetail problem = Problems.forStatus(status);
        response.setStatus(status.value());
        ServletServerHttpResponse output = new ServletServerHttpResponse(response);
        converter.write(problem, MediaType.APPLICATION_PROBLEM_JSON, output);
        output.flush();
    }
}
