package io.github.shtaigen.reshima.list;

import java.text.Normalizer;
import java.util.Locale;

/** Name normalization for duplicates (BR-13). The only place it is computed (ADR-009). */
final class ItemName {

    private static final int HEBREW_MARKS_FIRST = 0x0591;
    private static final int HEBREW_MARKS_LAST = 0x05C7;

    private ItemName() {
    }

    /**
     * The ADR-009 function, in this order: (1) NFKC; (2) remove every character in U+0591..U+05C7 whose type
     * is {@code NON_SPACING_MARK} (niqqud, shin and sin dots, cantillation; maqaf, paseq, sof pasuq and nun
     * hafukha are not marks and stay); (3) {@code strip()} and replace every run of
     * {@link Character#isWhitespace} characters with one U+0020; (4) {@code toLowerCase(Locale.ROOT)}.
     * A name of marks only gives an empty string.
     */
    static String normalize(String name) {
        String nfkc = Normalizer.normalize(name, Normalizer.Form.NFKC);
        String withoutMarks = removeHebrewMarks(nfkc);
        String collapsed = collapseWhitespace(withoutMarks.strip());
        return collapsed.toLowerCase(Locale.ROOT);
    }

    private static String removeHebrewMarks(String s) {
        StringBuilder out = new StringBuilder(s.length());
        s.codePoints()
                .filter(cp -> !(cp >= HEBREW_MARKS_FIRST && cp <= HEBREW_MARKS_LAST
                        && Character.getType(cp) == Character.NON_SPACING_MARK))
                .forEach(out::appendCodePoint);
        return out.toString();
    }

    private static String collapseWhitespace(String s) {
        StringBuilder out = new StringBuilder(s.length());
        boolean inRun = false;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isWhitespace(cp)) {
                if (!inRun) {
                    out.append(' ');
                    inRun = true;
                }
            } else {
                out.appendCodePoint(cp);
                inRun = false;
            }
        }
        return out.toString();
    }
}
