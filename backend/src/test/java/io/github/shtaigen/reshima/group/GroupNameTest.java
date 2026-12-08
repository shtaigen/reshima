package io.github.shtaigen.reshima.group;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** BR-16 as ADR-007 states it: strip, 1..50 code points, no NUL; one failure, in the order blank, length, NUL. */
class GroupNameTest {

    static final String EMOJI = "😀";

    @Test
    void br16_nullAndBlank_mustNotBeBlank() {
        assertThat(GroupName.violation(GroupName.normalize(null))).contains(GroupName.BLANK);
        assertThat(GroupName.violation(GroupName.normalize(""))).contains(GroupName.BLANK);
        assertThat(GroupName.violation(GroupName.normalize(" \t\n "))).contains(GroupName.BLANK);
    }

    @Test
    void br16_lengthInCodePointsAfterStrip() {
        assertThat(GroupName.violation(GroupName.normalize("  " + "a".repeat(50) + "  "))).isEmpty();
        assertThat(GroupName.normalize("  " + "a".repeat(50) + "  ")).isEqualTo("a".repeat(50));
        assertThat(GroupName.violation(GroupName.normalize("a".repeat(51)))).contains(GroupName.TOO_LONG);

        String emoji50 = EMOJI.repeat(50);
        assertThat(emoji50.length()).isEqualTo(100);
        assertThat(GroupName.violation(emoji50)).isEmpty();
        assertThat(GroupName.violation(EMOJI.repeat(51))).contains(GroupName.TOO_LONG);
    }

    @Test
    void br16_nul() {
        assertThat(GroupName.violation(GroupName.normalize("Fam\0ily"))).contains(GroupName.NUL);
        // strip() does not remove NUL (not whitespace), so a NUL alone is not blank.
        assertThat(GroupName.normalize("\0")).isEqualTo("\0");
        assertThat(GroupName.violation(GroupName.normalize("\0"))).contains(GroupName.NUL);
    }

    @Test
    void br16_severalFailures_firstInOrderBlankLengthNul() {
        assertThat(GroupName.violation("a".repeat(50) + "\0")).contains(GroupName.TOO_LONG);
    }
}
