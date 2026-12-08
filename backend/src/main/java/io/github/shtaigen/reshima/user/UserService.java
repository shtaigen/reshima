package io.github.shtaigen.reshima.user;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** User provisioning (ADR-006, FR-01). */
@Service
public class UserService {

    static final String EMAIL_CLAIM = "email";
    static final String NAME_CLAIM = "name";

    private final UserRepository users;

    UserService(UserRepository users) {
        this.users = users;
    }

    /**
     * Resolves the caller by {@code sub} (= {@code firebase_uid}). Creates the row if absent; two
     * concurrent first requests do not fail (insert with {@code on conflict do nothing}, then select).
     * Updates {@code email} and {@code display_name} when they changed.
     *
     * @param jwt a token that passed the ADR-006 checks, so {@code sub} is a string of 1 to 128 code points
     */
    @Transactional
    public CurrentUser resolve(Jwt jwt) {
        String firebaseUid = jwt.getSubject();
        String email = UserProvisioning.email(stringClaim(jwt, EMAIL_CLAIM));
        String displayName = UserProvisioning.displayName(stringClaim(jwt, NAME_CLAIM), email);

        User user = users.findByFirebaseUid(firebaseUid).orElseGet(() -> {
            users.insertIfAbsent(firebaseUid, email, displayName, Instant.now().truncatedTo(ChronoUnit.MICROS));
            return users.findByFirebaseUid(firebaseUid).orElseThrow();
        });
        if (!Objects.equals(user.getEmail(), email)) {
            user.setEmail(email);
        }
        if (!user.getDisplayName().equals(displayName)) {
            user.setDisplayName(displayName);
        }
        return new CurrentUser(user.getId(), user.getEmail(), user.getDisplayName());
    }

    /** A claim that is not a JSON string counts as absent (custom claims reach us raw from Nimbus). */
    private static @Nullable String stringClaim(Jwt jwt, String name) {
        return jwt.getClaims().get(name) instanceof String value ? value : null;
    }
}
