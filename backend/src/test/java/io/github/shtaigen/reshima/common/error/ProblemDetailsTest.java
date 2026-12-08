package io.github.shtaigen.reshima.common.error;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.shtaigen.reshima.support.ApiTest;
import io.github.shtaigen.reshima.support.TestJwt;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Every Spring MVC error is RFC 9457 Problem Details with the ADR-005 texts (NFR-03): no {@code type},
 * {@code title} = reason phrase, fixed {@code detail}; {@code errors} only for bean validation and
 * without rejected values; never an exception message or an input value.
 */
class ProblemDetailsTest extends ApiTest {

    static final String BASE = "/api/test/problems";

    @Test
    void adr005_beanValidation_400_withErrors_withoutRejectedValues() throws Exception {
        String body = perform(post(BASE + "/validated").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"REJECTED-VALUE-123\",\"count\":null}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json("""
                        {"title":"Bad Request","status":400,"detail":"The request is invalid.",
                         "errors":[{"field":"count"},{"field":"name"}]}""", JsonCompareMode.LENIENT))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("REJECTED-VALUE-123", "rejected", "\"type\"");
        assertThat(body).contains("\"message\"");

        // Own reason: valid values pass.
        perform(post(BASE + "/validated").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"abc\",\"count\":1}"))
                .andExpect(status().isOk());
    }

    @Test
    void adr005_parameterValidation_400_withErrors() throws Exception {
        String body = perform(get(BASE + "/positive").param("n", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json("""
                        {"title":"Bad Request","status":400,"detail":"The request is invalid.",
                         "errors":[{"field":"n"}]}""", JsonCompareMode.LENIENT))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("\"type\"");
        perform(get(BASE + "/positive").param("n", "1")).andExpect(status().isOk());
    }

    @Test
    void adr005_unreadableJson_400_withoutErrors() throws Exception {
        String body = perform(post(BASE + "/validated").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": SECRET-INPUT"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(fixedBody(400, "Bad Request", ProblemTexts.BAD_REQUEST), JsonCompareMode.STRICT))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("SECRET-INPUT");
    }

    @Test
    void adr005_floatForAnInteger_400_withoutErrors() throws Exception {
        perform(post(BASE + "/count").contentType(MediaType.APPLICATION_JSON).content("{\"count\":1.5}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(fixedBody(400, "Bad Request", ProblemTexts.BAD_REQUEST), JsonCompareMode.STRICT));
        // Own reason: an integer passes (with accept-float-as-int on, 1.5 would have become 1).
        perform(post(BASE + "/count").contentType(MediaType.APPLICATION_JSON).content("{\"count\":1}"))
                .andExpect(status().isOk());
    }

    @Test
    void adr005_wrongParameterType_400_withoutErrors() throws Exception {
        String body = perform(get(BASE + "/typed").param("n", "SECRET-INPUT"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(fixedBody(400, "Bad Request", ProblemTexts.BAD_REQUEST), JsonCompareMode.STRICT))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("SECRET-INPUT");
    }

    @Test
    void adr005_wrongMediaType_415() throws Exception {
        perform(post(BASE + "/json").contentType(MediaType.TEXT_PLAIN).content("x"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(fixedBody(415, "Unsupported Media Type", ProblemTexts.UNSUPPORTED_MEDIA_TYPE),
                        JsonCompareMode.STRICT));
    }

    @Test
    void adr005_wrongMethod_405() throws Exception {
        perform(delete(BASE + "/boom"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(fixedBody(405, "Method Not Allowed", ProblemTexts.METHOD_NOT_ALLOWED),
                        JsonCompareMode.STRICT));
    }

    @Test
    void adr005_unknownPathAuthenticated_404() throws Exception {
        perform(get("/api/does-not-exist"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(fixedBody(404, "Not Found", ProblemTexts.NOT_FOUND), JsonCompareMode.STRICT));
    }

    @Test
    void nfr03_unexpectedException_500_fixedDetail_noExceptionMessage() throws Exception {
        String body = perform(get(BASE + "/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(fixedBody(500, "Internal Server Error", ProblemTexts.INTERNAL_SERVER_ERROR),
                        JsonCompareMode.STRICT))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("secret-message", "IllegalStateException");
    }

    private ResultActions perform(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(bearer(request, TestJwt.valid().build()));
    }

    static String fixedBody(int status, String title, String detail) {
        return "{\"title\":\"" + title + "\",\"status\":" + status + ",\"detail\":\"" + detail + "\"}";
    }
}
