package io.github.shtaigen.reshima.group;

import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Group name rule BR-16 as ADR-007 states it: {@code strip()}, then 1..50 code points (as
 * {@code varchar(50)} counts), no NUL. A missing or null name is treated as empty. When several checks
 * fail, only the first one in the order blank, length, NUL is reported.
 */
final class GroupName {

    static final int MAX_CODE_POINTS = 50;
    static final String BLANK = "must not be blank";
    static final String TOO_LONG = "must be at most 50 characters";
    static final String NUL = "must not contain NUL characters";

    private GroupName() {
    }

    /** The name as stored: stripped with {@link String#strip()}; null becomes empty. */
    static String normalize(@Nullable String raw) {
        return raw == null ? "" : raw.strip();
    }

    /** The first failed check for a normalized name, or empty if the name is valid. */
    static Optional<String> violation(String normalized) {
        if (normalized.isEmpty()) {
            return Optional.of(BLANK);
        }
        if (normalized.codePointCount(0, normalized.length()) > MAX_CODE_POINTS) {
            return Optional.of(TOO_LONG);
        }
        if (normalized.indexOf('\0') >= 0) {
            return Optional.of(NUL);
        }
        return Optional.empty();
    }
}
