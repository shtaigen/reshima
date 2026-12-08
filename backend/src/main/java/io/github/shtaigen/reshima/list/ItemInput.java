package io.github.shtaigen.reshima.list;

import io.github.shtaigen.reshima.common.error.InvalidFieldException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.jspecify.annotations.Nullable;

/**
 * Validation of an item's fields as ADR-007 states it (BR-04, BR-05). Pure Java, run before any database
 * query. One {@code errors} entry: the first failed check in the order of fields {@code name},
 * {@code quantity}, {@code note}, and inside a field in the order below. Messages are fixed texts, never the
 * value. Defaults are applied by {@link ListService} before this runs.
 */
final class ItemInput {

    static final int NAME_MAX_CODE_POINTS = 100;
    static final int NOTE_MAX_CODE_POINTS = 200;
    static final BigDecimal QUANTITY_MAX = new BigDecimal("9999");
    static final int QUANTITY_SCALE = 2;

    static final String BLANK = "must not be blank";
    static final String NAME_TOO_LONG = "must be at most 100 characters";
    static final String NOTE_TOO_LONG = "must be at most 200 characters";
    static final String NUL = "must not contain NUL characters";
    static final String NOT_POSITIVE = "must be greater than 0";
    static final String TOO_LARGE = "must be at most 9999";
    static final String TOO_MANY_DECIMALS = "must have at most 2 decimal places";

    private ItemInput() {
    }

    static NewItem validate(@Nullable String rawName, BigDecimal quantity, Unit unit, Category category,
                            @Nullable String rawNote) {
        String name = rawName == null ? "" : rawName.strip();
        if (name.isEmpty()) {
            throw invalid("name", BLANK);
        }
        if (codePoints(name) > NAME_MAX_CODE_POINTS) {
            throw invalid("name", NAME_TOO_LONG);
        }
        if (name.indexOf('\0') >= 0) {
            throw invalid("name", NUL);
        }

        if (quantity.signum() <= 0) {
            throw invalid("quantity", NOT_POSITIVE);
        }
        if (quantity.compareTo(QUANTITY_MAX) > 0) {
            throw invalid("quantity", TOO_LARGE);
        }
        // 1.500 and 1e2 are valid (ADR-007). Cheap also for 1e-999999999: the unscaled value has one digit.
        if (quantity.stripTrailingZeros().scale() > QUANTITY_SCALE) {
            throw invalid("quantity", TOO_MANY_DECIMALS);
        }

        String note = rawNote == null ? null : rawNote.strip();
        if (note != null && note.isEmpty()) {
            note = null;
        }
        if (note != null && codePoints(note) > NOTE_MAX_CODE_POINTS) {
            throw invalid("note", NOTE_TOO_LONG);
        }
        if (note != null && note.indexOf('\0') >= 0) {
            throw invalid("note", NUL);
        }

        // Exact after the checks above; the value is then as numeric(6,2) stores it (ADR-007).
        BigDecimal stored = quantity.setScale(QUANTITY_SCALE, RoundingMode.UNNECESSARY);
        return new NewItem(name, ItemName.normalize(name), stored, unit, category, note);
    }

    private static int codePoints(String s) {
        return s.codePointCount(0, s.length());
    }

    private static InvalidFieldException invalid(String field, String message) {
        return new InvalidFieldException(field, message);
    }
}
