package io.github.shtaigen.reshima.list;

import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The {@code If-None-Match} condition of the active list view (ADR-010, "Grammar of {@code If-None-Match}"),
 * parsed by our own rule and never by Spring's {@code ETag.parse} (lenient: skips junk, accepts {@code *} with
 * tags) or {@code HttpHeaders.getIfNoneMatch()} (throws on a malformed value). The grammar is RFC 9110's:
 * <ul>
 * <li>all header lines are combined into one comma-separated list (§5.3); empty elements and a leading or
 * trailing comma are ignored (§5.6.1.2); optional whitespace is SP and HTAB only;</li>
 * <li>each element is exactly {@code W/"..."} or {@code "..."}, {@code W/} case-sensitive, only {@code etagc}
 * inside the quotes ({@code %x21 / %x23-7E / %x80-FF}, §8.8.3), nothing after the closing quote;</li>
 * <li>{@code *} only as the whole value (§13.1.2).</li>
 * </ul>
 * Anything else is malformed and treated as absent, as is an empty header: the answer is then 200, never 400.
 * The value is never logged and never kept in {@link #toString()} (NFR-02).
 */
final class IfNoneMatch {

    static final IfNoneMatch ABSENT = new IfNoneMatch(false, Set.of());
    static final IfNoneMatch ANY = new IfNoneMatch(true, Set.of());

    private final boolean any;
    private final Set<String> opaqueTags;

    private IfNoneMatch(boolean any, Set<String> opaqueTags) {
        this.any = any;
        this.opaqueTags = opaqueTags;
    }

    /** The header lines as the servlet request gives them ({@code null} or no lines: absent). */
    static IfNoneMatch parse(@Nullable Enumeration<String> lines) {
        if (lines == null || !lines.hasMoreElements()) {
            return ABSENT;
        }
        StringBuilder combined = new StringBuilder();
        while (lines.hasMoreElements()) {
            if (!combined.isEmpty()) {
                combined.append(',');
            }
            combined.append(lines.nextElement());
        }
        return parse(combined.toString());
    }

    /** One combined field value. */
    static IfNoneMatch parse(String value) {
        Set<String> tags = new HashSet<>();
        boolean star = false;
        int elements = 0;
        int length = value.length();
        int i = 0;
        while (true) {
            i = skipWhitespace(value, i);
            if (i == length) {
                break;
            }
            if (value.charAt(i) == ',') { // an empty element
                i++;
                continue;
            }
            if (value.charAt(i) == '*') {
                star = true;
                i++;
            } else {
                if (value.startsWith("W/", i)) {
                    i += 2;
                }
                if (i == length || value.charAt(i) != '"') {
                    return ABSENT; // unquoted
                }
                int start = ++i;
                while (i < length && value.charAt(i) != '"') {
                    if (!isEtagc(value.charAt(i))) {
                        return ABSENT;
                    }
                    i++;
                }
                if (i == length) {
                    return ABSENT; // broken quote
                }
                tags.add(value.substring(start, i));
                i++;
            }
            elements++;
            i = skipWhitespace(value, i);
            if (i == length) {
                break;
            }
            if (value.charAt(i) != ',') {
                return ABSENT; // something after the element
            }
            i++;
        }
        if (elements == 0) {
            return ABSENT;
        }
        if (star) {
            return elements == 1 ? ANY : ABSENT;
        }
        return new IfNoneMatch(false, Set.copyOf(tags));
    }

    /** Weak comparison (RFC 9110 §8.8.3.2): {@code W/} is ignored on both sides; {@code *} matches. */
    boolean matches(ListETag current) {
        return any || opaqueTags.contains(current.opaqueTag());
    }

    private static int skipWhitespace(String value, int i) {
        while (i < value.length() && (value.charAt(i) == ' ' || value.charAt(i) == '\t')) {
            i++;
        }
        return i;
    }

    private static boolean isEtagc(char c) {
        return c == 0x21 || (c >= 0x23 && c <= 0x7E) || (c >= 0x80 && c <= 0xFF);
    }

    @Override
    public String toString() {
        return any ? "IfNoneMatch[*]" : "IfNoneMatch[" + opaqueTags.size() + " tags]";
    }
}
