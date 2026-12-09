package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** ADR-010 "Grammar of {@code If-None-Match}": one case per rule; the current ETag is {@code W/"12-3"}. */
class IfNoneMatchTest {

    static final ListETag CURRENT = new ListETag(12, 3);

    static boolean matches(String... lines) {
        return IfNoneMatch.parse(Collections.enumeration(List.of(lines))).matches(CURRENT);
    }

    @Test
    void adr010_etag_weakDecimalListIdAndRevision() {
        assertThat(CURRENT.headerValue()).isEqualTo("W/\"12-3\"");
        assertThat(CURRENT.opaqueTag()).isEqualTo("12-3");
    }

    @Test
    void adr010_noHeader_absent() {
        assertThat(IfNoneMatch.parse((java.util.Enumeration<String>) null).matches(CURRENT)).isFalse();
        assertThat(IfNoneMatch.parse(Collections.emptyEnumeration()).matches(CURRENT)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "W/\"12-3\"", "\"12-3\"", "*", " \t W/\"12-3\" \t ", "\"a\",W/\"12-3\"", "\"a\" , \t\"12-3\"",
            ", W/\"12-3\"", "W/\"12-3\",", ",,W/\"12-3\",,", "\"a\", , \"12-3\"", "\"\", W/\"12-3\"",
            "\"\u0080ÿ!#~\", W/\"12-3\""})
    void adr010_wellFormed_match(String value) {
        assertThat(matches(value)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"W/\"12-4\"", "\"13-3\"", "\"\"", "\"a\", \"b\"", "W/\"3\"", "W/\"12-3 \""})
    void adr010_wellFormedOrMalformed_noMatch(String value) {
        assertThat(matches(value)).isFalse();
    }

    /** Each malformed value contains the current tag, so "absent" is the only reason for no match. */
    @ParameterizedTest
    @ValueSource(strings = {
            "12-3",                         // unquoted
            "*, W/\"12-3\"",                // * with a tag
            "W/\"12-3\", *",
            "*, *",                         // * only as the whole value
            "W/\"12-3",                     // broken quote
            "W/\"12-3\", \"x",
            "W/\"12-3\", junk",             // junk element
            "W/\"12-3\"junk",               // junk after the closing quote
            "W/\"12-3\" W/\"12-3\"",        // no comma
            "w/\"12-3\"",                   // W/ is case-sensitive
            "W /\"12-3\"",
            "W/*",
            "\"a b\", W/\"12-3\"",          // SP inside the quotes
            "\"a\tb\", W/\"12-3\"",         // a control character inside the quotes
            "\"aĀ\", W/\"12-3\"",      // above 0xFF inside the quotes
            "\nW/\"12-3\"",                 // whitespace other than SP and HTAB
            "W/\"12-3\" "})
    void adr010_malformed_absent(String value) {
        assertThat(matches(value)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "\t", ",", " , ,"})
    void adr010_emptyHeader_absent(String value) {
        assertThat(matches(value)).isFalse();
    }

    @Test
    void adr010_lines_combinedIntoOneList() {
        assertThat(matches("\"a\"", "\"b\"", "W/\"12-3\"")).isTrue();
        assertThat(matches("", "W/\"12-3\"")).isTrue();          // an empty line next to a valid one
        assertThat(matches("\"a\"", "\"b\"", "\"c\"")).isFalse();
        assertThat(matches("*")).isTrue();
        assertThat(matches("*", "*")).isFalse();                 // `*, *`
        assertThat(matches("*", "W/\"12-3\"")).isFalse();        // * with a tag across lines
        assertThat(matches("W/\"12-3\"", "junk")).isFalse();     // junk on another line
    }

    @Test
    void nfr02_toString_withoutTheValue() {
        IfNoneMatch parsed = IfNoneMatch.parse(Collections.enumeration(List.of("W/\"secret-value\"")));
        assertThat(parsed.toString()).doesNotContain("secret");
    }
}
