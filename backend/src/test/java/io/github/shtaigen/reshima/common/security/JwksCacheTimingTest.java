package io.github.shtaigen.reshima.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.shtaigen.reshima.support.FakeJwksRetriever;
import io.github.shtaigen.reshima.support.TestJwt;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

/**
 * ADR-006 rate limit versus outage with an expiring cache. Uses the factory with a 2 s cache and a
 * 1 s rate-limit window, so the cache can expire within the test. The only tests in the suite that
 * sleep; every timing edge has a margin of at least 0.5 s, and the measured margins are printed
 * ({@code TIMING} lines) for the step report.
 *
 * <p>A {@code JwtException} that is not a {@code BadJwtException} becomes
 * {@code AuthenticationServiceException} in Spring and so 503 (ADR-005); a {@code BadJwtException}
 * becomes 401.
 */
class JwksCacheTimingTest {

    static final Duration TTL = Duration.ofMillis(2_000);
    static final Duration WINDOW = Duration.ofMillis(1_000);
    static final long MIN_MARGIN_MS = 500;

    final FakeJwksRetriever jwks = new FakeJwksRetriever();
    final JwtDecoder decoder = FirebaseJwtDecoders.create("reshima-1", jwks, TTL, WINDOW);

    @Test
    void adr006_expiredCacheAndOutageLongerThanTwoFetches_staysUnavailable_thenRecovers() throws Exception {
        decoder.decode(TestJwt.valid().build()); // fetch 1: cached, window 1 opens
        long loadedAt = System.currentTimeMillis(); // cache expires at or before loadedAt + TTL

        sleepUntil(loadedAt + TTL.toMillis() + MIN_MARGIN_MS); // cache expired, window 1 over
        jwks.fail(true);

        long firstAttemptStart = System.currentTimeMillis(); // window 2 opens at or after this
        long expiredFor = firstAttemptStart - (loadedAt + TTL.toMillis());
        for (int attempt = 1; attempt <= 3; attempt++) {
            assertThatThrownBy(() -> decoder.decode(TestJwt.valid().build()))
                    .as("attempt %d", attempt)
                    .isInstanceOf(JwtException.class)
                    .isNotInstanceOf(BadJwtException.class); // 503, never 401
        }
        long lastAttemptEnd = System.currentTimeMillis();
        long windowLeft = firstAttemptStart + WINDOW.toMillis() - lastAttemptEnd;

        // Fetches 2 and 3 failed and used up window 2; the 3rd attempt was refused without a fetch.
        assertThat(jwks.fetchCount()).isEqualTo(3);
        report("expired-cache outage", "cache expired for %d ms before attempt 1; %d ms of window 2 left after attempt 3",
                expiredFor, windowLeft);
        assertThat(expiredFor).isGreaterThanOrEqualTo(MIN_MARGIN_MS);
        assertThat(windowLeft).isGreaterThanOrEqualTo(MIN_MARGIN_MS);

        // After window 2 the next request fetches again; Google is back.
        long firstAttemptEnd = lastAttemptEnd; // window 2 opened before this
        sleepUntil(firstAttemptEnd + WINDOW.toMillis() + MIN_MARGIN_MS);
        jwks.fail(false);
        decoder.decode(TestJwt.valid().build());
        assertThat(jwks.fetchCount()).isEqualTo(4);
    }

    @Test
    void adr006_rateLimitedUnknownKidWithUnexpiredCache_isNoMatchingKey() {
        long start = System.currentTimeMillis();
        decoder.decode(TestJwt.valid().build()); // fetch 1, window opens at or after start

        assertThatThrownBy(() -> decoder.decode(TestJwt.valid().kid("unknown-1").build()))
                .isInstanceOf(BadJwtException.class); // fetch 2
        assertThatThrownBy(() -> decoder.decode(TestJwt.valid().kid("unknown-2").build()))
                .isInstanceOf(BadJwtException.class); // rate-limited, cache unexpired: 401
        long end = System.currentTimeMillis();

        assertThat(jwks.fetchCount()).isEqualTo(2);
        long windowLeft = start + WINDOW.toMillis() - end;
        report("rate-limited unknown kid", "%d ms of the window left after the last decode", windowLeft);
        assertThat(windowLeft).isGreaterThanOrEqualTo(MIN_MARGIN_MS);
    }

    @Test
    void adr006_productionValues_cache5Minutes_window30Seconds() {
        assertThat(FirebaseJwtDecoders.CACHE_TTL).isEqualTo(Duration.ofMinutes(5));
        assertThat(FirebaseJwtDecoders.RATE_LIMIT_INTERVAL).isEqualTo(Duration.ofSeconds(30));
    }

    private static void sleepUntil(long epochMillis) throws InterruptedException {
        long wait = epochMillis - System.currentTimeMillis();
        if (wait > 0) {
            Thread.sleep(wait);
        }
    }

    private static void report(String test, String format, Object... args) {
        System.out.println("TIMING " + test + ": " + String.format(format, args));
    }
}
