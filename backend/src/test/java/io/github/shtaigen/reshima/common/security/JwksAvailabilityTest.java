package io.github.shtaigen.reshima.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.shtaigen.reshima.support.ApiTest;
import io.github.shtaigen.reshima.support.TestJwt;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MvcResult;

/**
 * JWK Set outage (503, ADR-005) versus rate-limited unknown {@code kid} (401, ADR-006), through the
 * filter chain with the production decoder bean. Each test needs an empty cache and a fresh
 * rate-limit window, which live inside the decoder bean, so the context is rebuilt before each test.
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class JwksAvailabilityTest extends ApiTest {

    static final String UNAVAILABLE_BODY = """
            {"title":"Service Unavailable","status":503,"detail":"Authentication is temporarily unavailable."}""";

    @BeforeEach
    @AfterEach
    void resetFake() {
        JWKS.reset();
    }

    @Test
    void adr005_outageFromTheStart_longerThanTwoFetches_every_request_503() throws Exception {
        JWKS.fail(true);
        String token = TestJwt.valid().build();

        for (int request = 1; request <= 4; request++) {
            assertUnavailable(token);
        }
        // Two fetches per window, failed ones included; requests 3 and 4 were refused without a fetch.
        assertThat(JWKS.fetchCount()).isEqualTo(2);

        // Google is back, but the window is used up and nothing is cached: still 503, no fetch.
        JWKS.fail(false);
        assertUnavailable(token);
        assertThat(JWKS.fetchCount()).isEqualTo(2);
    }

    @Test
    void adr006_unknownKidWithUnexpiredCachedSet_rateLimited_401() throws Exception {
        mvc.perform(bearer(get("/api/me"), TestJwt.valid().build())).andExpect(status().isOk()); // fetch 1
        assertThat(JWKS.fetchCount()).isEqualTo(1);

        assertUnauthorized(TestJwt.valid().kid("unknown-1").build()); // fetch 2, key still absent
        assertThat(JWKS.fetchCount()).isEqualTo(2);
        assertUnauthorized(TestJwt.valid().kid("unknown-2").build()); // rate-limited, cache unexpired: 401
        assertThat(JWKS.fetchCount()).isEqualTo(2);

        mvc.perform(bearer(get("/api/me"), TestJwt.valid().build())).andExpect(status().isOk()); // from the cache
        assertThat(JWKS.fetchCount()).isEqualTo(2);
    }

    @Test
    void adr005_unknownKidWithUnexpiredCachedSet_fetchFails_503() throws Exception {
        mvc.perform(bearer(get("/api/me"), TestJwt.valid().build())).andExpect(status().isOk()); // fetch 1

        JWKS.fail(true);
        assertUnavailable(TestJwt.valid().kid("unknown-1").build()); // fetch 2 fails
        assertThat(JWKS.fetchCount()).isEqualTo(2);

        // A known kid is still served from the cache.
        mvc.perform(bearer(get("/api/me"), TestJwt.valid().build())).andExpect(status().isOk());
    }

    private void assertUnavailable(String token) throws Exception {
        MvcResult result = mvc.perform(bearer(get("/api/me"), token))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(UNAVAILABLE_BODY, JsonCompareMode.STRICT))
                .andReturn();
        String body = result.getResponse().getContentAsString();
        assertThat(body).doesNotContain("googleapis", "unavailable (test)", "Exception", token);
    }

    private void assertUnauthorized(String token) throws Exception {
        mvc.perform(bearer(get("/api/me"), token))
                .andExpect(status().isUnauthorized())
                .andExpect(content().json(TokenValidationTest.UNAUTHORIZED_BODY, JsonCompareMode.STRICT));
    }
}
