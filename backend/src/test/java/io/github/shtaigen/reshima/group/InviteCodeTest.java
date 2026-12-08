package io.github.shtaigen.reshima.group;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** BR-15 and ADR-007: the generator and the join input rule, without Spring. */
class InviteCodeTest {

    @Test
    void br15_generator_tenCharactersOfTheAlphabet_everyCharacterSeen() {
        InviteCodeGenerator generator = new InviteCodeGenerator();
        Set<Character> seen = new HashSet<>();
        for (int i = 0; i < 10_000; i++) {
            String code = generator.next();
            assertThat(code).hasSize(10);
            for (char c : code.toCharArray()) {
                assertThat(InviteCode.ALPHABET.indexOf(c)).as("character %s of %s", c, code).isNotNegative();
                seen.add(c);
            }
        }
        assertThat(seen).hasSize(32);
    }

    @Test
    void br15_alphabetIsCrockfordBase32_withoutILOU() {
        assertThat(InviteCode.ALPHABET).hasSize(32).doesNotContain("I", "L", "O", "U");
    }

    @Test
    void adr007_normalize_acceptsTheWaysAPersonTypesACode() {
        assertThat(InviteCode.normalize("ABCDEFGHJK")).contains("ABCDEFGHJK");
        assertThat(InviteCode.normalize("abcdefghjk")).contains("ABCDEFGHJK");
        assertThat(InviteCode.normalize("abcde-fghjk")).contains("ABCDEFGHJK");
        assertThat(InviteCode.normalize(" ABCDE FGHJK ")).contains("ABCDEFGHJK");
        assertThat(InviteCode.normalize("AB-CD E-FG HJK")).contains("ABCDEFGHJK");
        // I and L read as 1, O as 0 (Crockford decoding), in either case.
        assertThat(InviteCode.normalize("IL0O1ilo23")).contains("1100111023");
    }

    /**
     * Locale.ROOT upper-cases the dotless i (U+0131) to I, which then reads as 1. That follows the ADR-007
     * order (upper case, then the mapping) and gives no extra guessing power.
     */
    @Test
    void adr007_normalize_dotlessI_upperCasedThenMappedTo1() {
        assertThat(InviteCode.normalize("ıBCDEFGHJK")).contains("1BCDEFGHJK");
    }

    @Test
    void adr007_normalize_rejectsAnythingElse() {
        assertThat(InviteCode.normalize(null)).isEmpty();
        assertThat(InviteCode.normalize("")).isEmpty();
        assertThat(InviteCode.normalize("ABCDEFGHJU")).as("U").isEmpty();
        assertThat(InviteCode.normalize("ABCDEFGHJ")).as("9 characters").isEmpty();
        assertThat(InviteCode.normalize("ABCDEFGHJKM")).as("11 characters").isEmpty();
        assertThat(InviteCode.normalize("ABCDE\0GHJK")).as("NUL").isEmpty();
        assertThat(InviteCode.normalize("ABCDEFGHJ\0")).as("NUL instead of the 10th").isEmpty();
        assertThat(InviteCode.normalize("АBCDEFGHJK")).as("Cyrillic A").isEmpty();
        assertThat(InviteCode.normalize("ABCDE\tFGHJK")).as("tab: only spaces are removed").isEmpty();
        assertThat(InviteCode.normalize("ABCDE FGHJK")).as("no-break space").isEmpty();
        assertThat(InviteCode.normalize("ABCDE_FGHJK")).as("underscore").isEmpty();
    }
}
