package io.github.shtaigen.reshima.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.shtaigen.reshima.support.ApiTest;
import io.github.shtaigen.reshima.support.TestJwt;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.json.JsonCompareMode;

/**
 * ADR-006 token checks through the real filter chain and the production decoder bean. Every rejection
 * is 401 with the same fixed ADR-005 body and a plain {@code WWW-Authenticate: Bearer}, whatever the
 * reason. Each negative test also sends the same token with only the checked claim fixed and gets
 * 200, so it cannot pass because of another check.
 */
class TokenValidationTest extends ApiTest {

    static final String UNAUTHORIZED_BODY = """
            {"title":"Unauthorized","status":401,"detail":"Authentication is required."}""";

    @Autowired
    FirebaseProperties firebaseProperties;

    @Autowired
    JwtDecoder jwtDecoder;

    @Test
    void adr006_decoderBeanIsTheFirebaseDecoderForProjectReshima1() {
        assertThat(firebaseProperties.projectId()).isEqualTo("reshima-1");
        assertThat(jwtDecoder).isInstanceOf(NimbusJwtDecoder.class);
    }

    @Test
    void adr006_validToken_200() throws Exception {
        assertAccepted(TestJwt.valid().build());
    }

    @Test
    void adr006_noToken_401() throws Exception {
        mvc.perform(get("/api/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(UNAUTHORIZED_BODY, JsonCompareMode.STRICT));
        assertAccepted(TestJwt.valid().build());
    }

    @Test
    void adr006_unknownPathWithoutToken_401() throws Exception {
        mvc.perform(get("/api/does-not-exist"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().json(UNAUTHORIZED_BODY, JsonCompareMode.STRICT));
        mvc.perform(get("/no-api-prefix"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().json(UNAUTHORIZED_BODY, JsonCompareMode.STRICT));
    }

    @Test
    void adr006_malformedToken_401() throws Exception {
        assertRejected("not-a-jwt");
        assertRejected("a.b.c");
        assertAccepted(TestJwt.valid().build());
    }

    @Test
    void adr006_wrongSignature_401() throws Exception {
        TestJwt.Builder token = TestJwt.valid();
        assertRejected(token.signedWith(TestJwt.OTHER_KEY_SAME_KID).build());
        assertAccepted(token.signedWith(TestJwt.KEY).build());
    }

    @Test
    void adr006_hs256_401() throws Exception {
        TestJwt.Builder token = TestJwt.valid();
        assertRejected(token.buildHs256());
        assertAccepted(token.build());
    }

    @Test
    void adr006_algNone_401() throws Exception {
        TestJwt.Builder token = TestJwt.valid();
        assertRejected(token.buildUnsigned());
        assertAccepted(token.build());
    }

    // --- exp / nbf: Spring's JwtTimestampValidator, 60 s skew ---

    @Test
    void adr006_expired_401() throws Exception {
        long now = now();
        // iat and auth_time before exp, so only exp is wrong (Spring also rejects exp <= iat).
        TestJwt.Builder token = TestJwt.valid().claim("iat", now - 600).claim("auth_time", now - 600)
                .claim("exp", now - 120);
        assertRejected(token.build());
        assertAccepted(token.claim("exp", now + 3600).build());
    }

    @Test
    void adr006_expiredWithinSkew_200() throws Exception {
        long now = now();
        assertAccepted(TestJwt.valid().claim("iat", now - 600).claim("auth_time", now - 600)
                .claim("exp", now - 30).build());
    }

    @Test
    void adr006_expMissing_401() throws Exception {
        TestJwt.Builder token = TestJwt.valid().without("exp");
        assertRejected(token.build());
        assertAccepted(token.claim("exp", now() + 3600).build());
    }

    @Test
    void adr006_nbfInFuture_401() throws Exception {
        TestJwt.Builder token = TestJwt.valid().claim("nbf", now() + 120);
        assertRejected(token.build());
        assertAccepted(token.claim("nbf", now() - 10).build());
    }

    // --- iat / auth_time: our FirebaseTimesValidator, 60 s skew ---

    @Test
    void adr006_iatInFuture_401() throws Exception {
        TestJwt.Builder token = TestJwt.valid().claim("iat", now() + 120);
        assertRejected(token.build());
        assertAccepted(token.claim("iat", now() - 10).build());
    }

    @Test
    void adr006_iatMissing_401() throws Exception {
        // Spring fills a missing iat with exp - 1 s; our converter removes it again. exp is close to
        // now, so the filled-in iat would be within the 60 s skew and pass: only the converter
        // wrapper makes this 401 (a far exp would be caught as "iat in the future" instead).
        long now = now();
        TestJwt.Builder token = TestJwt.valid().claim("auth_time", now - 600).claim("exp", now + 30).without("iat");
        assertRejected(token.build());
        assertAccepted(token.claim("iat", now - 10).build());
    }

    @Test
    void adr006_authTimeMissing_401() throws Exception {
        TestJwt.Builder token = TestJwt.valid().without("auth_time");
        assertRejected(token.build());
        assertAccepted(token.claim("auth_time", now() - 20).build());
    }

    @Test
    void adr006_authTimeInFuture_401() throws Exception {
        TestJwt.Builder token = TestJwt.valid().claim("auth_time", now() + 120);
        assertRejected(token.build());
        assertAccepted(token.claim("auth_time", now() - 20).build());
    }

    // --- iss / aud: Spring's JwtIssuerValidator and JwtAudienceValidator ---

    @Test
    void adr006_wrongIssuer_401() throws Exception {
        TestJwt.Builder token = TestJwt.valid().claim("iss", "https://securetoken.google.com/other-project");
        assertRejected(token.build());
        assertAccepted(token.claim("iss", TestJwt.ISSUER).build());
    }

    @Test
    void adr006_wrongAudience_401() throws Exception {
        TestJwt.Builder token = TestJwt.valid().claim("aud", "other-project");
        assertRejected(token.build());
        assertAccepted(token.claim("aud", TestJwt.PROJECT_ID).build());
    }

    // --- sub: our FirebaseSubjectValidator, at most 128 code points ---

    @Test
    void adr006_subMissing_401() throws Exception {
        TestJwt.Builder token = TestJwt.valid();
        String sub = token.sub();
        assertRejected(token.without("sub").build());
        assertAccepted(token.claim("sub", sub).build());
    }

    @Test
    void adr006_subBlank_401() throws Exception {
        TestJwt.Builder token = TestJwt.valid();
        String sub = token.sub();
        assertRejected(token.claim("sub", "   ").build());
        assertAccepted(token.claim("sub", sub).build());
    }

    @Test
    void adr006_sub129CodePoints_401_128CodePoints_200() throws Exception {
        String base = TestJwt.valid().sub(); // fresh per run, 40 characters
        String sub128 = base + "a".repeat(128 - base.length() - 1) + "😀"; // 128 code points, 129 chars
        String sub129 = base + "a".repeat(128 - base.length()) + "😀";
        assertThat(sub128.codePointCount(0, sub128.length())).isEqualTo(128);
        assertThat(sub128.length()).isEqualTo(129);
        assertThat(sub129.codePointCount(0, sub129.length())).isEqualTo(129);

        assertRejected(TestJwt.valid().claim("sub", sub129).build());
        assertAccepted(TestJwt.valid().claim("sub", sub128).build());
    }

    // --- claims of the wrong type: always 401, never 500 or 503 ---

    @Test
    void adr006_iatAsString_401() throws Exception {
        assertWrongTypeRejected("iat", String.valueOf(now() - 10), now() - 10);
    }

    @Test
    void adr006_expAsString_401() throws Exception {
        assertWrongTypeRejected("exp", String.valueOf(now() + 3600), now() + 3600);
    }

    @Test
    void adr006_nbfAsString_401() throws Exception {
        assertWrongTypeRejected("nbf", String.valueOf(now() - 10), now() - 10);
    }

    @Test
    void adr006_authTimeAsNumericString_401() throws Exception {
        assertWrongTypeRejected("auth_time", String.valueOf(now() - 20), now() - 20);
    }

    @Test
    void adr006_authTimeAsNonNumericString_401() throws Exception {
        assertWrongTypeRejected("auth_time", "abc", now() - 20);
    }

    @Test
    void adr006_authTimeAsBoolean_401() throws Exception {
        assertWrongTypeRejected("auth_time", true, now() - 20);
    }

    @Test
    void adr006_subAsNumber_401() throws Exception {
        // Nimbus turns a numeric sub into a string; our validator checks the raw type.
        long numeric = 1_000_000_000L + (System.nanoTime() % 1_000_000_000L);
        assertWrongTypeRejected("sub", numeric, String.valueOf(numeric));
    }

    @Test
    void adr006_audAsObject_401() throws Exception {
        assertWrongTypeRejected("aud", Map.of("x", TestJwt.PROJECT_ID), TestJwt.PROJECT_ID);
    }

    @Test
    void adr006_issAsNumber_401() throws Exception {
        assertWrongTypeRejected("iss", 123, TestJwt.ISSUER);
    }

    private void assertWrongTypeRejected(String claim, Object wrongType, Object rightType) throws Exception {
        TestJwt.Builder token = TestJwt.valid();
        assertRejected(token.claim(claim, wrongType).build());
        assertAccepted(token.claim(claim, rightType).build());
    }

    private void assertRejected(String token) throws Exception {
        mvc.perform(bearer(get("/api/me"), token))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(UNAUTHORIZED_BODY, JsonCompareMode.STRICT));
    }

    private void assertAccepted(String token) throws Exception {
        mvc.perform(bearer(get("/api/me"), token)).andExpect(status().isOk());
    }

    private static long now() {
        return Instant.now().getEpochSecond();
    }
}
