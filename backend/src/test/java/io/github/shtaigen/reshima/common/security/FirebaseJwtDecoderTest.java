package io.github.shtaigen.reshima.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.shtaigen.reshima.support.FakeJwksRetriever;
import io.github.shtaigen.reshima.support.TestJwt;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/**
 * The production factory without Spring and without the network (ADR-006): JWK Set URL, no fetch at
 * startup, issuer and audience from the project id, key rotation, the rate limit on unknown
 * {@code kid}s and the cache. Every test builds a fresh decoder, so cache and rate limit start empty.
 */
class FirebaseJwtDecoderTest {

    final FakeJwksRetriever jwks = new FakeJwksRetriever();

    @Test
    void adr006_fetchesOnlyTheFixedJwkSetUrl() {
        JwtDecoder decoder = FirebaseJwtDecoders.create("reshima-1", jwks);

        decoder.decode(TestJwt.valid().build());

        assertThat(jwks.requestedUrls()).containsExactly(FirebaseJwtDecoders.JWK_SET_URL);
        assertThat(FirebaseJwtDecoders.JWK_SET_URL).isEqualTo(
                "https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com");
    }

    @Test
    void adr006_noFetchWhenBuilt_firstDecodeFetchesOnce() {
        JwtDecoder decoder = FirebaseJwtDecoders.create("reshima-1", jwks);
        assertThat(jwks.fetchCount()).isZero();

        decoder.decode(TestJwt.valid().build());
        assertThat(jwks.fetchCount()).isEqualTo(1);
    }

    @Test
    void adr006_cache_sameKidAgain_noNewFetch() {
        JwtDecoder decoder = FirebaseJwtDecoders.create("reshima-1", jwks);

        decoder.decode(TestJwt.valid().build());
        decoder.decode(TestJwt.valid().build());
        decoder.decode(TestJwt.valid().build());

        assertThat(jwks.fetchCount()).isEqualTo(1);
    }

    @Test
    void adr006_issuerAndAudienceDeriveFromTheProjectId() {
        JwtDecoder otherProject = FirebaseJwtDecoders.create("other-project", jwks);

        assertThatThrownBy(() -> otherProject.decode(TestJwt.valid().build()))
                .isInstanceOf(BadJwtException.class);
        assertThat(otherProject.decode(TestJwt.valid()
                .claim("iss", "https://securetoken.google.com/other-project")
                .claim("aud", "other-project")
                .build()).getAudience()).containsExactly("other-project");
    }

    @Test
    void adr006_keyRotation_newKidFetchesAgainAndIsAccepted() {
        JwtDecoder decoder = FirebaseJwtDecoders.create("reshima-1", jwks);
        decoder.decode(TestJwt.valid().build()); // fetch 1

        jwks.serve(TestJwt.KEY.toPublicJWK(), TestJwt.ROTATED_KEY.toPublicJWK());
        decoder.decode(TestJwt.valid().signedWith(TestJwt.ROTATED_KEY).build()); // unknown kid: fetch 2

        assertThat(jwks.fetchCount()).isEqualTo(2);
    }

    @Test
    void adr006_rateLimit_unknownKidsWithACachedSet_401WithoutAThirdFetch() {
        JwtDecoder decoder = FirebaseJwtDecoders.create("reshima-1", jwks);
        decoder.decode(TestJwt.valid().build()); // fetch 1 opens the 30 s window

        assertThatThrownBy(() -> decoder.decode(TestJwt.valid().kid("unknown-1").build()))
                .isInstanceOf(BadJwtException.class); // fetch 2, key still absent
        assertThatThrownBy(() -> decoder.decode(TestJwt.valid().kid("unknown-2").build()))
                .isInstanceOf(BadJwtException.class); // rate-limited: no fetch, still 401

        assertThat(jwks.fetchCount()).isEqualTo(2);
        // The cached set still works.
        decoder.decode(TestJwt.valid().build());
        assertThat(jwks.fetchCount()).isEqualTo(2);
    }

    @Test
    void adr006_iatMissing_expNearNow_rejected() {
        // Spring would fill iat = exp - 1 s, which is within the skew here; our converter removes it.
        long now = Instant.now().getEpochSecond();
        JwtDecoder decoder = FirebaseJwtDecoders.create("reshima-1", jwks);
        TestJwt.Builder token = TestJwt.valid().claim("exp", now + 30).without("iat");

        assertThatThrownBy(() -> decoder.decode(token.build())).isInstanceOf(BadJwtException.class);
        assertThat(decoder.decode(token.claim("iat", now - 10).build()).getIssuedAt()).isNotNull();
    }

    @Test
    void adr006_wrongClaimTypesNimbusRejects_401_beforeAnyJwksFetch() {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> wrongTypes = Map.of(
                "iat", String.valueOf(now - 10),
                "exp", String.valueOf(now + 3600),
                "nbf", String.valueOf(now - 10),
                "aud", Map.of("x", "reshima-1"),
                "iss", 123);
        wrongTypes.forEach((claim, value) -> {
            JwtDecoder decoder = FirebaseJwtDecoders.create("reshima-1", jwks);
            assertThatThrownBy(() -> decoder.decode(TestJwt.valid().claim(claim, value).build()))
                    .as(claim)
                    .isInstanceOf(BadJwtException.class);
        });
        assertThat(jwks.fetchCount()).isZero();
    }

    @Test
    void adr006_wrongClaimTypesOurValidatorsReject_401() {
        JwtDecoder decoder = FirebaseJwtDecoders.create("reshima-1", jwks);
        long now = Instant.now().getEpochSecond();
        Map<String, Object> wrongTypes = Map.of(
                "sub", 12345L,
                "auth_time", "abc");
        wrongTypes.forEach((claim, value) ->
                assertThatThrownBy(() -> decoder.decode(TestJwt.valid().claim(claim, value).build()))
                        .as(claim)
                        .isInstanceOf(BadJwtException.class));
        assertThatThrownBy(() -> decoder.decode(TestJwt.valid().claim("auth_time", String.valueOf(now - 20)).build()))
                .isInstanceOf(BadJwtException.class);
        assertThatThrownBy(() -> decoder.decode(TestJwt.valid().claim("auth_time", true).build()))
                .isInstanceOf(BadJwtException.class);
    }
}
