package io.github.shtaigen.reshima.common.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;

/**
 * ADR-006: {@code iat} and {@code auth_time} present and not in the future (60 s skew).
 * Spring checks neither.
 *
 * <p>Never throws: a validator that throws escapes {@code NimbusJwtDecoder.decode} unwrapped and
 * would end as a 500. So claims are read raw, never through {@code getClaimAsInstant}, which throws
 * for an unconvertible value.
 * <ul>
 *   <li>{@code iat} is an {@link Instant}: Nimbus accepts only a JSON number and Spring's
 *       converter turns it into an Instant. If the token has no {@code iat}, our converter
 *       removes the one Spring derives from {@code exp}.</li>
 *   <li>{@code auth_time} is a custom claim that Nimbus keeps raw. Only a JSON number is
 *       accepted; a string (even a numeric one), a boolean or an object fails.</li>
 * </ul>
 */
final class FirebaseTimesValidator implements OAuth2TokenValidator<Jwt> {

    static final String AUTH_TIME = "auth_time";

    private static final Logger log = LoggerFactory.getLogger(FirebaseTimesValidator.class);

    private final Duration clockSkew;
    private final Clock clock;

    FirebaseTimesValidator(Duration clockSkew, Clock clock) {
        this.clockSkew = Objects.requireNonNull(clockSkew);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        try {
            Instant latest = clock.instant().plus(clockSkew);

            if (!(jwt.getClaims().get(JwtClaimNames.IAT) instanceof Instant issuedAt)) {
                return failure("iat is missing or not a timestamp");
            }
            if (issuedAt.isAfter(latest)) {
                return failure("iat is in the future");
            }

            if (!(jwt.getClaims().get(AUTH_TIME) instanceof Number authTimeSeconds)) {
                return failure("auth_time is missing or not a number");
            }
            Instant authTime = Instant.ofEpochSecond(authTimeSeconds.longValue());
            if (authTime.isAfter(latest)) {
                return failure("auth_time is in the future");
            }
            return OAuth2TokenValidatorResult.success();
        } catch (RuntimeException e) {
            log.debug("Time claims check failed with {}", e.getClass().getName());
            return failure("time claims could not be checked");
        }
    }

    private static OAuth2TokenValidatorResult failure(String description) {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, description, null));
    }
}
