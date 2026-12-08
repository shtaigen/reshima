package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** BR-13: the normalization function of ADR-009, its four steps in order. */
class ItemNameTest {

    @Test
    void br13_fullWidthLetters_nfkcThenLowerCase() {
        assertThat(ItemName.normalize("ＭＩＬＫ")).isEqualTo("milk");
    }

    @Test
    void br13_whitespace_strippedAndCollapsedToOneSpace() {
        assertThat(ItemName.normalize("  Milk \t\n Bread  ")).isEqualTo("milk bread");
    }

    /** NFKC maps U+00A0 to U+0020 (step 1); {@code isWhitespace} alone would not treat it as whitespace. */
    @Test
    void br13_noBreakSpaceBetweenWords_isASpace() {
        assertThat(ItemName.normalize("Milk Bread")).isEqualTo("milk bread");
        assertThat(ItemName.normalize("Milk   Bread")).isEqualTo("milk bread");
    }

    @Test
    void br13_niqqudRemoved() {
        assertThat(ItemName.normalize("חָלָב")).isEqualTo("חלב");
        assertThat(ItemName.normalize("חָלָב")).isEqualTo(ItemName.normalize("חלב"));
    }

    /** U+FB2A (shin with shin dot) decomposes under NFKC into U+05E9 + U+05C1; the dot is a mark (step 2). */
    @Test
    void br13_hebrewPresentationForm_decomposedAndDotRemoved() {
        assertThat(ItemName.normalize("שׁ")).isEqualTo("ש");
    }

    /** Maqaf U+05BE is punctuation, not a mark: it stays. */
    @Test
    void br13_maqafKept() {
        assertThat(ItemName.normalize("בית־ספר")).isEqualTo("בית־ספר");
    }

    @Test
    void br13_cyrillic_lowerCased() {
        assertThat(ItemName.normalize("МОЛОКО")).isEqualTo("молоко");
    }

    /**
     * {@code Locale.ROOT}: dotted capital I (U+0130) lower-cases to {@code i} + combining dot above (U+0307),
     * not to the Turkish dotless rules. Lower-casing is the last step, so the result is not recomposed.
     */
    @Test
    void br13_dottedCapitalI_lowerCasedWithLocaleRoot() {
        assertThat(ItemName.normalize("İ")).isEqualTo("i̇");
        assertThat(ItemName.normalize("I")).isEqualTo("i");
    }

    @Test
    void br13_marksOnly_normalizeToEmpty() {
        assertThat(ItemName.normalize("ַָ")).isEmpty();
    }
}
