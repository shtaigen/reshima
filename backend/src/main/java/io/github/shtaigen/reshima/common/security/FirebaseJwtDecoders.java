package io.github.shtaigen.reshima.common.security;

import com.nimbusds.jose.jwk.source.JWKSetBasedJWKSource;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.util.ResourceRetriever;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtAudienceValidator;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.MappedJwtClaimSetConverter;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * Builds the decoder for Firebase ID tokens (ADR-006). Production and tests call the same factory;
 * only the {@link ResourceRetriever} differs, so tests never use the network.
 */
public final class FirebaseJwtDecoders {

    /** The {@code jwks_uri} of https://securetoken.google.com/reshima-1/.well-known/openid-configuration. */
    public static final String JWK_SET_URL =
            "https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com";

    public static final String ISSUER_PREFIX = "https://securetoken.google.com/";

    static final Duration CLOCK_SKEW = Duration.ofSeconds(60);
    static final Duration CACHE_TTL = Duration.ofMinutes(5);
    static final Duration CACHE_REFRESH_TIMEOUT = Duration.ofSeconds(15); // Nimbus default
    static final Duration RATE_LIMIT_INTERVAL = Duration.ofSeconds(30);

    private FirebaseJwtDecoders() {
    }

    /** The production decoder: cache 5 minutes, at most two fetches per 30 s window (ADR-006). */
    public static NimbusJwtDecoder create(String projectId, ResourceRetriever retriever) {
        return create(projectId, retriever, CACHE_TTL, RATE_LIMIT_INTERVAL);
    }

    /** Shorter times only so that a test can let the cache expire. */
    static NimbusJwtDecoder create(String projectId, ResourceRetriever retriever,
                                   Duration cacheTtl, Duration rateLimitInterval) {
        JWKSource<SecurityContext> built = JWKSourceBuilder.<SecurityContext>create(jwkSetUrl(), retriever)
                .cache(cacheTtl.toMillis(), CACHE_REFRESH_TIMEOUT.toMillis())
                .rateLimited(rateLimitInterval.toMillis())
                .refreshAheadCache(false)   // no background thread (ADR-006)
                .retrying(false)            // default, written out (ADR-006)
                .outageTolerant(false)      // default, written out: no stale keys (ADR-006)
                .build();
        if (!(built instanceof JWKSetBasedJWKSource<SecurityContext> setBased)) {
            // Nimbus 10.9.1 returns JWKSetBasedJWKSource when no failover is set; fail at startup if that changes.
            throw new IllegalStateException("Unexpected JWK source type: " + built.getClass().getName());
        }

        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSource(new RateLimitAsNoKeyJwkSource(setBased))
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .build();
        decoder.setClaimSetConverter(claimSetConverter());
        decoder.setJwtValidator(validator(projectId));
        return decoder;
    }

    /**
     * Spring's default converter, except that an {@code iat} the token did not contain is removed
     * again: {@code MappedJwtClaimSetConverter} fills a missing {@code iat} with {@code exp - 1 s},
     * and then the "iat present" check (ADR-006) could never fail.
     */
    static Converter<Map<String, Object>, Map<String, Object>> claimSetConverter() {
        MappedJwtClaimSetConverter spring = MappedJwtClaimSetConverter.withDefaults(Map.of());
        return claims -> {
            Map<String, Object> converted = spring.convert(claims);
            if (!claims.containsKey(JwtClaimNames.IAT)) {
                converted.remove(JwtClaimNames.IAT);
            }
            return converted;
        };
    }

    /** One chain, check by check as in ADR-006. Any failure is 401. */
    static OAuth2TokenValidator<Jwt> validator(String projectId) {
        JwtTimestampValidator timestamps = new JwtTimestampValidator(CLOCK_SKEW);
        timestamps.setAllowEmptyExpiryClaim(false); // Spring allows a missing exp by default
        return new DelegatingOAuth2TokenValidator<>(
                timestamps,
                new JwtIssuerValidator(ISSUER_PREFIX + projectId),
                new JwtAudienceValidator(projectId),
                new FirebaseTimesValidator(CLOCK_SKEW, Clock.systemUTC()),
                new FirebaseSubjectValidator());
    }

    private static URL jwkSetUrl() {
        try {
            return URI.create(JWK_SET_URL).toURL();
        } catch (MalformedURLException e) {
            throw new IllegalStateException(e);
        }
    }
}
