package io.github.shtaigen.shoppinglist.feature.groups

enum class NameCheck { OK, BLANK, TOO_LONG }

/**
 * BR-16 on the client, equal to the server's `GroupName` and never stricter (NFR-04): Java
 * `String.strip()`, then 1..50 code points. NUL is left to the server (400 → "The name is not valid.").
 *
 * Stripping uses `Character.isWhitespace` per code point, as `String.strip()` does. Kotlin `trim()`
 * would also remove no-break spaces (U+00A0, U+2007, U+202F), which the server keeps, and so would
 * reject names the server accepts. `String.strip()` itself needs API 33; minSdk is 26.
 */
object GroupName {
    const val MAX_CODE_POINTS = 50

    fun strip(raw: String): String {
        var start = 0
        while (start < raw.length) {
            val cp = raw.codePointAt(start)
            if (!Character.isWhitespace(cp)) break
            start += Character.charCount(cp)
        }
        var end = raw.length
        while (end > start) {
            val cp = raw.codePointBefore(end)
            if (!Character.isWhitespace(cp)) break
            end -= Character.charCount(cp)
        }
        return raw.substring(start, end)
    }

    /** Code points of the stripped name: the value of the "n/50" counter and of [check]. */
    fun length(raw: String): Int {
        val stripped = strip(raw)
        return stripped.codePointCount(0, stripped.length)
    }

    fun check(raw: String): NameCheck {
        val length = length(raw)
        return when {
            length == 0 -> NameCheck.BLANK
            length > MAX_CODE_POINTS -> NameCheck.TOO_LONG
            else -> NameCheck.OK
        }
    }
}
