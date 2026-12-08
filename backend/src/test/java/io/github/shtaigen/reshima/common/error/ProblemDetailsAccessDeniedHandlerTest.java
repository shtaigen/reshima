package io.github.shtaigen.reshima.common.error;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;

/** 403 from Spring Security as Problem Details (ADR-005). No endpoint uses roles yet, so it is called directly. */
class ProblemDetailsAccessDeniedHandlerTest {

    @Test
    void adr005_accessDenied_403_fixedBody() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        new ProblemDetailsAccessDeniedHandler().handle(
                new MockHttpServletRequest("GET", "/api/anything"), response, new AccessDeniedException("secret-reason"));

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(MediaType.parseMediaType(response.getContentType())).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        JSONAssert.assertEquals("""
                {"title":"Forbidden","status":403,"detail":"Access is denied."}""",
                response.getContentAsString(), JSONCompareMode.STRICT);
        assertThat(response.getContentAsString()).doesNotContain("secret-reason");
    }
}
