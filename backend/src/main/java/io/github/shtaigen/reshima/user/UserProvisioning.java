package io.github.shtaigen.reshima.user;

import org.jspecify.annotations.Nullable;

/**
 * The provisioning rules of ADR-006 as pure functions. All lengths are counted in code points, like
 * PostgreSQL {@code varchar(n)}.
 */
final class UserProvisioning {

    static final int EMAIL_MAX_CODE_POINTS = 320;
    static final int DISPLAY_NAME_MAX_CODE_POINTS = 100;
    static final String FALLBACK_DISPLAY_NAME = "User";

    private UserProvisioning() {
    }

    /** Claim {@code email} as given; null if absent, longer than 320 code points or containing NUL. */
    static @Nullable String email(@Nullable String claim) {
        if (claim == null
                || claim.indexOf('\0') >= 0
                || claim.codePointCount(0, claim.length()) > EMAIL_MAX_CODE_POINTS) {
            return null;
        }
        return claim;
    }

    /**
     * Claim {@code name} stripped; if blank or absent, the part of the stored email before its last
     * {@code @} (the whole value if it has no {@code @}); if that is blank too or there is no stored
     * email, {@code User}. NUL characters are removed and the result is cut to 100 code points
     * without splitting a surrogate pair.
     *
     * <p>NUL characters are removed from the name before the blank check, so a name of only NULs
     * (and spaces) falls back like a blank one instead of ending as an empty display name. The
     * stored email never contains NUL ({@link #email(String)}).
     *
     * @param storedEmail the email as {@link #email(String)} returns it
     */
    static String displayName(@Nullable String nameClaim, @Nullable String storedEmail) {
        String candidate = nameClaim == null ? "" : nameClaim.replace("\0", "").strip();
        if (candidate.isBlank() && storedEmail != null) {
            int at = storedEmail.lastIndexOf('@');
            candidate = at >= 0 ? storedEmail.substring(0, at) : storedEmail;
        }
        if (candidate.isBlank()) {
            candidate = FALLBACK_DISPLAY_NAME;
        }
        return cutToCodePoints(candidate, DISPLAY_NAME_MAX_CODE_POINTS);
    }

    private static String cutToCodePoints(String value, int maxCodePoints) {
        if (value.codePointCount(0, value.length()) <= maxCodePoints) {
            return value;
        }
        // offsetByCodePoints counts a surrogate pair as one code point, so the cut never splits it.
        return value.substring(0, value.offsetByCodePoints(0, maxCodePoints));
    }
}
