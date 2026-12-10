package io.github.shtaigen.reshima.list;

import io.github.shtaigen.reshima.common.error.InvalidFieldException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashSet;
import java.util.Set;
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
    static final String DELTA_ZERO = "must not be 0";
    /** Field check of a delta and the result check in {@link WeekList#changeQuantity} (ADR-007). */
    static final String RESULT_TOO_LARGE = "must not make the quantity more than 9999";
    static final String RESULT_NOT_POSITIVE = "must not make the quantity 0 or less";

    /** ADR-007 Copy API: at most this many ids in one copy (step 1g-3 review). */
    static final int ITEM_IDS_MAX = 500;
    static final String ITEM_IDS_EMPTY = "must not be empty";
    static final String ITEM_IDS_TOO_MANY = "must contain at most 500 ids";
    static final String ITEM_IDS_REPEATED = "must not repeat an id";

    private ItemInput() {
    }

    /**
     * The field checks of a copy's {@code itemIds} (ADR-007 Copy API), before any database query; 400 with one
     * entry {@code itemIds}, the first failed check in this order: empty; more than 500 ids; an id twice. The
     * messages never contain an id.
     *
     * @return the ids as a set (the order does not matter: items are processed in the source week's order)
     */
    static Set<Long> validateItemIds(long[] itemIds) {
        if (itemIds.length == 0) {
            throw invalid("itemIds", ITEM_IDS_EMPTY);
        }
        if (itemIds.length > ITEM_IDS_MAX) {
            throw invalid("itemIds", ITEM_IDS_TOO_MANY);
        }
        Set<Long> ids = new HashSet<>();
        for (long id : itemIds) {
            if (!ids.add(id)) {
                throw invalid("itemIds", ITEM_IDS_REPEATED);
            }
        }
        return ids;
    }

    /**
     * The field checks of a quantity delta (ADR-007, BR-05), before any database query; 400 with one entry
     * {@code delta}, the first failed check in this order: 0; more than 2 decimal places; {@code >= 9999} or
     * {@code <= -9999}, which no quantity in (0, 9999] can absorb. Every check is cheap also for
     * {@code 1e999999999} and {@code 1e-999999999} (no expansion of the unscaled value); the sum with a
     * quantity, which could build a number of a billion digits, is never computed for such a value.
     *
     * @return the delta with scale 2 (exact after the checks), so the result keeps the scale of
     *         {@code numeric(6,2)} whatever the delta's form ({@code 1e2}, {@code 0.500})
     */
    static BigDecimal validateDelta(BigDecimal delta) {
        if (delta.signum() == 0) {
            throw invalid("delta", DELTA_ZERO);
        }
        if (delta.stripTrailingZeros().scale() > QUANTITY_SCALE) {
            throw invalid("delta", TOO_MANY_DECIMALS);
        }
        if (delta.compareTo(QUANTITY_MAX) >= 0) {
            throw invalid("delta", RESULT_TOO_LARGE);
        }
        if (delta.compareTo(QUANTITY_MAX.negate()) <= 0) {
            throw invalid("delta", RESULT_NOT_POSITIVE);
        }
        return delta.setScale(QUANTITY_SCALE, RoundingMode.UNNECESSARY);
    }

    static NewItem validate(@Nullable String rawName, BigDecimal quantity, Unit unit, Category category,
                            @Nullable String rawNote) {
        String name = validName(rawName);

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

        String note = validNote(rawNote);

        // Exact after the checks above; the value is then as numeric(6,2) stores it (ADR-007).
        BigDecimal stored = quantity.setScale(QUANTITY_SCALE, RoundingMode.UNNECESSARY);
        return new NewItem(name, ItemName.normalize(name), stored, unit, category, note);
    }

    /**
     * FR-14 edit (ADR-007): the add's checks of {@code name} and then {@code note}, before any database query;
     * {@code name_normalized} recomputed (BR-13). {@code unit} and {@code category} are required and checked
     * for null by the controller.
     */
    static ItemEdit validateEdit(@Nullable String rawName, Unit unit, Category category, @Nullable String rawNote) {
        String name = validName(rawName);
        String note = validNote(rawNote);
        return new ItemEdit(name, ItemName.normalize(name), unit, category, note);
    }

    /** BR-04 name: stripped; blank (also missing or null), more than 100 code points, NUL → 400. */
    private static String validName(@Nullable String rawName) {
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
        return name;
    }

    /** BR-04 note: stripped, null when empty; more than 200 code points, NUL → 400. */
    private static @Nullable String validNote(@Nullable String rawNote) {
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
        return note;
    }

    private static int codePoints(String s) {
        return s.codePointCount(0, s.length());
    }

    private static InvalidFieldException invalid(String field, String message) {
        return new InvalidFieldException(field, message);
    }
}
