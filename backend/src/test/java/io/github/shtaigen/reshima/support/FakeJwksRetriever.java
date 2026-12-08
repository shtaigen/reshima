package io.github.shtaigen.reshima.support;

import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.util.Resource;
import com.nimbusds.jose.util.ResourceRetriever;
import io.github.shtaigen.reshima.common.security.FirebaseJwtDecoders;
import java.io.IOException;
import java.net.URL;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Stands in for Google's JWK Set endpoint (ADR-006): serves the test public keys, only at the
 * production {@link FirebaseJwtDecoders#JWK_SET_URL}. Any other URL fails, so a valid token is
 * accepted only if the decoder asks the right URL. Counts fetches; can simulate an outage.
 */
public final class FakeJwksRetriever implements ResourceRetriever {

    private volatile List<JWK> keys = List.of(TestJwt.KEY.toPublicJWK());
    private volatile boolean failing;
    private final AtomicInteger fetches = new AtomicInteger();
    private final List<String> requestedUrls = new CopyOnWriteArrayList<>();

    @Override
    public Resource retrieveResource(URL url) throws IOException {
        requestedUrls.add(url.toString());
        fetches.incrementAndGet();
        if (!FirebaseJwtDecoders.JWK_SET_URL.equals(url.toString())) {
            throw new IOException("Unexpected URL (test)");
        }
        if (failing) {
            throw new IOException("JWK Set unavailable (test)");
        }
        return new Resource(new JWKSet(keys).toString(), "application/json");
    }

    public void serve(JWK... publicKeys) {
        this.keys = List.of(publicKeys);
    }

    public void fail(boolean fail) {
        this.failing = fail;
    }

    public int fetchCount() {
        return fetches.get();
    }

    public List<String> requestedUrls() {
        return List.copyOf(requestedUrls);
    }

    /** Back to the default key, not failing, counters at zero. */
    public void reset() {
        keys = List.of(TestJwt.KEY.toPublicJWK());
        failing = false;
        fetches.set(0);
        requestedUrls.clear();
    }
}
