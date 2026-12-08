package io.github.shtaigen.reshima.common.error;

import java.util.Map;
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

    /** 409: {@code detail} chosen by the reason and the extension member {@code code} (ADR-005). */
    public static ProblemDetail conflict(ConflictCode code) {
        return conflict(code, Map.of());
    }

    /** 409 with further extension members after {@code code}, for example {@code duplicate} (ADR-005). */
    public static ProblemDetail conflict(ConflictCode code, Map<String, Object> members) {
        ProblemDetail problem = forStatus(HttpStatus.CONFLICT);
        problem.setDetail(ProblemTexts.forConflict(code));
        problem.setProperty("code", code.name());
        members.forEach(problem::setProperty);
        return problem;
    }
}
