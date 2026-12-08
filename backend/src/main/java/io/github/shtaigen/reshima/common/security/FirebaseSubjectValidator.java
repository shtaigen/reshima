package io.github.shtaigen.reshima.common.security;

import com.nimbusds.jwt.SignedJWT;
import java.text.ParseException;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;

/**
 * ADR-006: {@code sub} present, a string, not blank, at most 128 code points. Spring does not check it.
 *
 * <p>The type is checked on the raw payload: Nimbus {@code JWTClaimsSet.parse} turns a numeric
 * {@code sub} into a string ("compromise to enable interop with non-compliant libs"), so
 * {@link Jwt#getSubject()} cannot tell {@code 12345} from {@code "12345"}. The signature is already
 * verified when validators run, so the second parse reads trusted content.
 *
 * <p>Never throws (see {@link FirebaseTimesValidator}).
 */
final class FirebaseSubjectValidator implements OAuth2TokenValidator<Jwt> {

    static final int MAX_CODE_POINTS = 128;

    private static final Logger log = LoggerFactory.getLogger(FirebaseSubjectValidator.class);

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        try {
            Map<String, Object> rawClaims = SignedJWT.parse(jwt.getTokenValue()).getPayload().toJSONObject();
            if (rawClaims == null) {
                return failure("payload is not a JSON object");
            }
            if (!(rawClaims.get(JwtClaimNames.SUB) instanceof String subject)) {
                return failure("sub is missing or not a string");
            }
            if (subject.isBlank()) {
                return failure("sub is blank");
            }
            if (subject.codePointCount(0, subject.length()) > MAX_CODE_POINTS) {
                return failure("sub is too long");
            }
            return OAuth2TokenValidatorResult.success();
        } catch (ParseException | RuntimeException e) {
            log.debug("Subject check failed with {}", e.getClass().getName());
            return failure("sub could not be checked");
        }
    }

    private static OAuth2TokenValidatorResult failure(String description) {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, description, null));
    }
}
