package io.github.shtaigen.reshima.common.error;

import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;

/**
 * Builds Problem Details bodies as ADR-005 fixes them: no {@code type} (so {@code about:blank}),
 * {@code title} = the HTTP reason phrase, {@code detail} = the fixed text for the status.
 */
public final class Problems {

    private Problems() {
    }

    public static ProblemDetail forStatus(HttpStatusCode status) {
        ProblemDetail problem = ProblemDetail.forStatus(status);
        HttpStatus known = HttpStatus.resolve(status.value());
        problem.setTitle(known != null ? known.getReasonPhrase() : null);
        ProblemTexts.forStatus(status).ifPresent(problem::setDetail);
        return problem;
    }
}
