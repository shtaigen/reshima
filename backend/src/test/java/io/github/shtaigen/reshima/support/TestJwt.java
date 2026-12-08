package io.github.shtaigen.reshima.support;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.PlainHeader;
import com.nimbusds.jose.PlainObject;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Firebase-like ID tokens signed in the test (ADR-006, ADR-016): no network, no real keys.
 * The payload is a raw JSON map, so a test can put any claim with any JSON type.
 */
public final class TestJwt {

    public static final String PROJECT_ID = "reshima-1";
    public static final String ISSUER = "https://securetoken.google.com/" + PROJECT_ID;

    /** The key the fake JWK Set serves by default. */
    public static final RSAKey KEY = rsaKey("test-kid-1");
    /** Same {@code kid} as {@link #KEY}, different key pair: a wrong signature. */
    public static final RSAKey OTHER_KEY_SAME_KID = rsaKey("test-kid-1");
    /** A key the fake serves only after a rotation. */
    public static final RSAKey ROTATED_KEY = rsaKey("test-kid-2");

    private TestJwt() {
    }

    /** A token that passes every ADR-006 check, with a fresh {@code sub}. */
    public static Builder valid() {
        long now = Instant.now().getEpochSecond();
        return new Builder()
                .claim("iss", ISSUER)
                .claim("aud", PROJECT_ID)
                .claim("sub", "uid-" + UUID.randomUUID())
                .claim("iat", now - 10)
                .claim("auth_time", now - 20)
                .claim("exp", now + 3600)
                .claim("name", "Alice Example")
                .claim("email", "alice@example.com");
    }

    public static RSAKey rsaKey(String kid) {
        try {
            return new RSAKeyGenerator(2048).keyID(kid).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    public static final class Builder {

        private final Map<String, Object> claims = new LinkedHashMap<>();
        private RSAKey key = KEY;
        private String kid = KEY.getKeyID();

        public Builder claim(String name, Object value) {
            claims.put(name, value);
            return this;
        }

        public Builder without(String name) {
            claims.remove(name);
            return this;
        }

        /** Signs with this key and uses its {@code kid}. */
        public Builder signedWith(RSAKey signingKey) {
            this.key = signingKey;
            this.kid = signingKey.getKeyID();
            return this;
        }

        /** Overrides the {@code kid} header only. */
        public Builder kid(String keyId) {
            this.kid = keyId;
            return this;
        }

        public Object get(String name) {
            return claims.get(name);
        }

        public String sub() {
            return (String) claims.get("sub");
        }

        /** RS256, as Firebase signs. */
        public String build() {
            try {
                JWSObject jws = new JWSObject(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(kid).build(),
                        new Payload(new LinkedHashMap<>(claims)));
                jws.sign(new RSASSASigner(key));
                return jws.serialize();
            } catch (JOSEException e) {
                throw new IllegalStateException(e);
            }
        }

        /** HS256 with a shared secret: must be rejected (RS256 only). */
        public String buildHs256() {
            try {
                JWSObject jws = new JWSObject(new JWSHeader.Builder(JWSAlgorithm.HS256).keyID(kid).build(),
                        new Payload(new LinkedHashMap<>(claims)));
                jws.sign(new MACSigner("0123456789abcdef0123456789abcdef".getBytes()));
                return jws.serialize();
            } catch (JOSEException e) {
                throw new IllegalStateException(e);
            }
        }

        /** {@code alg: none}, unsigned: must be rejected. */
        public String buildUnsigned() {
            return new PlainObject(new PlainHeader(), new Payload(new LinkedHashMap<>(claims))).serialize();
        }
    }
}
