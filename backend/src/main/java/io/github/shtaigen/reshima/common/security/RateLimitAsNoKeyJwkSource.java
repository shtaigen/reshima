package io.github.shtaigen.reshima.common.security;

import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSelector;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.JWKSetBasedJWKSource;
import com.nimbusds.jose.jwk.source.JWKSetCacheRefreshEvaluator;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.RateLimitReachedException;
import com.nimbusds.jose.proc.SecurityContext;
import java.util.List;
import java.util.Objects;

/**
 * Turns a rate-limited JWK Set fetch into "no matching key" (401), but only while an unexpired
 * JWK Set is cached (ADR-006).
 *
 * <p>Nimbus {@code RateLimitedJWKSetSource} allows two fetches per 30 s window, and failed fetches
 * count too. Without this class every {@link RateLimitReachedException} would become a plain
 * {@code JwtException} in Spring, and so 503. Two cases must be told apart:
 * <ul>
 *   <li>An unexpired set is cached and the token's {@code kid} is not in it (a forged token or a
 *       key rotation within the window): 401. The cached set is returned by
 *       {@code getJWKSet(noRefresh, ..)} without a fetch.</li>
 *   <li>No usable set is cached (an outage, an expired cache): {@code getJWKSet(noRefresh, ..)}
 *       must load, the rate limiter refuses again, and the original exception is rethrown: 503.
 *       The client treats 401 as a bad token and would sign the user out during a Google outage.</li>
 * </ul>
 * The cache cannot be read directly ({@code AbstractCachingJWKSetSource.getCachedJWKSet()} is
 * package-private in Nimbus 10.9.1), so the public {@code JWKSetSource} call is the check.
 */
final class RateLimitAsNoKeyJwkSource implements JWKSource<SecurityContext> {

    private final JWKSetBasedJWKSource<SecurityContext> delegate;

    RateLimitAsNoKeyJwkSource(JWKSetBasedJWKSource<SecurityContext> delegate) {
        this.delegate = Objects.requireNonNull(delegate);
    }

    @Override
    public List<JWK> get(JWKSelector jwkSelector, SecurityContext context) throws KeySourceException {
        try {
            return delegate.get(jwkSelector, context);
        } catch (RateLimitReachedException limited) {
            JWKSet cached;
            try {
                cached = delegate.getJWKSetSource()
                        .getJWKSet(JWKSetCacheRefreshEvaluator.noRefresh(), System.currentTimeMillis(), context);
            } catch (KeySourceException noUsableSet) {
                throw limited; // no unexpired set cached: 503
            }
            return jwkSelector.select(cached); // unexpired set without the kid: empty, so 401
        }
    }
}
