package io.github.shtaigen.reshima.group;

import java.util.Locale;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Invite codes (BR-15, ADR-007): the Crockford Base32 alphabet, the length and the join input rule. */
public final class InviteCode {

    /** Crockford Base32: no I, L, O, U. */
    public static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    public static final int LENGTH = 10;

    private InviteCode() {
    }

    /**
     * Join input as Crockford Base32 reads it (ADR-007): spaces and hyphens removed, upper case
     * ({@code Locale.ROOT}), {@code I} and {@code L} → {@code 1}, {@code O} → {@code 0}. Empty unless the
     * result is exactly {@link #LENGTH} characters of {@link #ALPHABET}; then the caller answers 404 without
     * a query (this also keeps a NUL away from PostgreSQL).
     */
    public static Optional<String> normalize(@Nullable String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String code = raw.replace(" ", "").replace("-", "").toUpperCase(Locale.ROOT)
                .replace('I', '1').replace('L', '1').replace('O', '0');
        if (code.length() != LENGTH) {
            return Optional.empty();
        }
        for (int i = 0; i < code.length(); i++) {
            if (ALPHABET.indexOf(code.charAt(i)) < 0) {
                return Optional.empty();
            }
        }
        return Optional.of(code);
    }
}
