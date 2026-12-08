package io.github.shtaigen.reshima.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import io.github.shtaigen.reshima.support.TestJwt;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Our two ADR-006 validators directly. They must return a failure for every odd claim type and never
 * throw: a validator that throws escapes {@code NimbusJwtDecoder.decode} and would end as a 500.
 */
class FirebaseValidatorsTest {

    static final Instant NOW = Instant.parse("2026-12-08T12:00:00Z");
    static final Duration SKEW = Duration.ofSeconds(60);

    final FirebaseTimesValidator times = new FirebaseTimesValidator(SKEW, Clock.fixed(NOW, ZoneOffset.UTC));
    final FirebaseSubjectValidator subject = new FirebaseSubjectValidator();

    // --- FirebaseTimesValidator ---

    @Test
    void adr006_times_validIatAndAuthTime_success() {
        assertThat(times(NOW.minusSeconds(10), NOW.getEpochSecond() - 20).hasErrors()).isFalse();
    }

    @Test
    void adr006_times_withinSkew_success_beyondSkew_failure() {
        assertThat(times(NOW.plusSeconds(60), NOW.getEpochSecond()).hasErrors()).isFalse();
        assertThat(times(NOW.plusSeconds(61), NOW.getEpochSecond()).hasErrors()).isTrue();
        assertThat(times(NOW, NOW.getEpochSecond() + 60).hasErrors()).isFalse();
        assertThat(times(NOW, NOW.getEpochSecond() + 61).hasErrors()).isTrue();
    }

    @Test
    void adr006_times_authTimeOfEveryOddType_failureWithoutThrowing() {
        List<Object> oddValues = List.of(
                String.valueOf(NOW.getEpochSecond()), "abc", true, Map.of("x", 1), List.of(1),
                Double.MAX_VALUE, Long.MAX_VALUE);
        for (Object odd : oddValues) {
            OAuth2TokenValidatorResult result = assertDoesNotThrow(() -> times(NOW, odd), String.valueOf(odd));
            assertThat(result.hasErrors()).as(String.valueOf(odd)).isTrue();
        }
    }

    @Test
    void adr006_times_iatMissing_failureWithoutThrowing() {
        // A non-Instant iat cannot reach a validator: Nimbus rejects a non-number and Spring's
        // Jwt.Builder asserts the type (see TokenValidationTest.adr006_iatAsString_401).
        Jwt noIat = jwt(Map.of("auth_time", NOW.getEpochSecond(), "sub", "x"));
        assertThat(assertDoesNotThrow(() -> times.validate(noIat)).hasErrors()).isTrue();
    }

    @Test
    void adr006_times_authTimeMissing_failure() {
        Jwt noAuthTime = jwt(Map.of("iat", NOW, "sub", "x"));
        assertThat(assertDoesNotThrow(() -> times.validate(noAuthTime)).hasErrors()).isTrue();
    }

    // --- FirebaseSubjectValidator ---

    @Test
    void adr006_subject_string_success() {
        assertThat(subject(TestJwt.valid().build()).hasErrors()).isFalse();
    }

    @Test
    void adr006_subject_missingBlankNumberTooLong_failureWithoutThrowing() {
        assertThat(subject(TestJwt.valid().without("sub").build()).hasErrors()).isTrue();
        assertThat(subject(TestJwt.valid().claim("sub", " \t").build()).hasErrors()).isTrue();
        assertThat(subject(TestJwt.valid().claim("sub", 12345L).build()).hasErrors()).isTrue();
        assertThat(subject(TestJwt.valid().claim("sub", List.of("a")).build()).hasErrors()).isTrue();
        assertThat(subject(TestJwt.valid().claim("sub", "a".repeat(129)).build()).hasErrors()).isTrue();
        assertThat(subject(TestJwt.valid().claim("sub", "a".repeat(128)).build()).hasErrors()).isFalse();
    }

    @Test
    void adr006_subject_unparsableTokenValue_failureWithoutThrowing() {
        assertThat(subject("not-a-jwt").hasErrors()).isTrue();
        assertThat(subject("a.b.c").hasErrors()).isTrue();
    }

    private OAuth2TokenValidatorResult times(Instant iat, Object authTime) {
        return times.validate(jwt(Map.of("iat", iat, "auth_time", authTime, "sub", "x")));
    }

    private OAuth2TokenValidatorResult subject(String tokenValue) {
        Jwt jwt = Jwt.withTokenValue(tokenValue).header("alg", "RS256").claim("sub", "converted").build();
        return assertDoesNotThrow(() -> subject.validate(jwt));
    }

    private static Jwt jwt(Map<String, Object> claims) {
        return Jwt.withTokenValue("token").header("alg", "RS256").claims(c -> c.putAll(claims)).build();
    }
}
