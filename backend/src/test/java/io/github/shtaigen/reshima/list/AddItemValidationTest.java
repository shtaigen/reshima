package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Validation of the add (ADR-007; BR-04, BR-05; ADR-005 wrong JSON types and strings for numbers). Every
 * rejection proves its own reason: the status, the full body, the database unchanged (items and revision),
 * and the same request with only that cause removed gives 201.
 */
class AddItemValidationTest extends ListApiTest {

    static final String NAME_BLANK = invalid("name", "must not be blank");
    static final String NAME_TOO_LONG = invalid("name", "must be at most 100 characters");
    static final String NAME_NUL = invalid("name", "must not contain NUL characters");
    static final String QUANTITY_NOT_POSITIVE = invalid("quantity", "must be greater than 0");
    static final String QUANTITY_TOO_LARGE = invalid("quantity", "must be at most 9999");
    static final String QUANTITY_DECIMALS = invalid("quantity", "must have at most 2 decimal places");
    static final String NOTE_TOO_LONG = invalid("note", "must be at most 200 characters");
    static final String NOTE_NUL = invalid("note", "must not contain NUL characters");

    static final String EMOJI = "😀"; // one code point, two chars

    /** {@code bad} is rejected with {@code expected} and changes nothing; {@code fixed} (only the cause removed) → 201. */
    void assertRejected(Owner o, String bad, String expected, String fixed) throws Exception {
        List<?> before = state(o.group());

        MvcResult result = addItem(o, bad).andExpect(status().isBadRequest()).andReturn();

        JSONAssert.assertEquals(expected, body(result), true);
        assertThat(state(o.group())).as(bad).isEqualTo(before);
        addItem(o, fixed).andExpect(status().isCreated());
    }

    static String fields(Object... keyValues) {
        Map<String, Object> map = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return json(map);
    }

    // --- name (BR-04) ---

    @Test
    void br04_nameBlankNullOrMissing_mustNotBeBlank() throws Exception {
        Owner o = owner("Mom");
        assertRejected(o, fields("name", " \t\n "), NAME_BLANK, fields("name", " a \t\n "));
        assertRejected(o, "{\"name\":null,\"quantity\":2}", NAME_BLANK, "{\"name\":\"b\",\"quantity\":2}");
        assertRejected(o, "{\"quantity\":3}", NAME_BLANK, "{\"name\":\"c\",\"quantity\":3}");
        assertRejected(o, "{}", NAME_BLANK, "{\"name\":\"d\"}");
    }

    /** At most 100 code points after stripping, counted like varchar(100): a surrogate pair is one. */
    @Test
    void br04_nameLength_100CodePointsOk_101Rejected_alsoWithSurrogatePairs() throws Exception {
        Owner o = owner("Mom");
        assertRejected(o, fields("name", "a".repeat(101)), NAME_TOO_LONG, fields("name", "a".repeat(100)));
        assertRejected(o, fields("name", EMOJI.repeat(101)), NAME_TOO_LONG, fields("name", EMOJI.repeat(100)));
        // Stripping comes first: 100 code points with surrounding spaces is valid.
        addItem(o, fields("name", "  " + "b".repeat(100) + "  ")).andExpect(status().isCreated());
    }

    /** NUL is 400, never a 500 from PostgreSQL. */
    @Test
    void br04_nameWithNul_400() throws Exception {
        Owner o = owner("Mom");
        assertRejected(o, fields("name", "Mi\u0000lk"), NAME_NUL, fields("name", "Milk"));
    }

    // --- quantity (BR-05) ---

    @Test
    void br05_quantityRange() throws Exception {
        Owner o = owner("Mom");
        assertRejected(o, "{\"name\":\"q1\",\"quantity\":0}", QUANTITY_NOT_POSITIVE, "{\"name\":\"q1\",\"quantity\":0.01}");
        assertRejected(o, "{\"name\":\"q2\",\"quantity\":-1}", QUANTITY_NOT_POSITIVE, "{\"name\":\"q2\",\"quantity\":1}");
        assertRejected(o, "{\"name\":\"q3\",\"quantity\":9999.01}", QUANTITY_TOO_LARGE, "{\"name\":\"q3\",\"quantity\":9999}");
        assertRejected(o, "{\"name\":\"q4\",\"quantity\":1e999999999}", QUANTITY_TOO_LARGE, "{\"name\":\"q4\",\"quantity\":1e2}");
    }

    @Test
    void br05_quantityDecimals_atMost2_trailingZerosAndExponentValid() throws Exception {
        Owner o = owner("Mom");
        assertRejected(o, "{\"name\":\"d1\",\"quantity\":1.001}", QUANTITY_DECIMALS, "{\"name\":\"d1\",\"quantity\":1.500}");
        assertRejected(o, "{\"name\":\"d2\",\"quantity\":0.001}", QUANTITY_DECIMALS, "{\"name\":\"d2\",\"quantity\":0.01}");
    }

    /** A huge negative exponent: 400 for the decimals, and quickly (the unscaled value has one digit). */
    @Test
    void br05_quantityTinyExponent_decimals400_quickly() throws Exception {
        Owner o = owner("Mom");
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> assertRejected(o,
                "{\"name\":\"e1\",\"quantity\":1e-999999999}", QUANTITY_DECIMALS, "{\"name\":\"e1\",\"quantity\":1e-2}"));
    }

    // --- note (BR-04) ---

    @Test
    void br04_noteLength_200CodePointsOk_201Rejected() throws Exception {
        Owner o = owner("Mom");
        assertRejected(o, fields("name", "n1", "note", "x".repeat(201)), NOTE_TOO_LONG,
                fields("name", "n1", "note", "x".repeat(200)));
        assertRejected(o, fields("name", "n2", "note", EMOJI.repeat(201)), NOTE_TOO_LONG,
                fields("name", "n2", "note", EMOJI.repeat(200)));
    }

    @Test
    void br04_noteWithNul_400() throws Exception {
        Owner o = owner("Mom");
        assertRejected(o, fields("name", "n3", "note", "blue\u0000"), NOTE_NUL, fields("name", "n3", "note", "blue"));
    }

    // --- order between fields (ADR-007) ---

    @Test
    void adr007_order_blankNameAndQuantity0_onlyName() throws Exception {
        Owner o = owner("Mom");
        assertRejected(o, "{\"name\":\" \",\"quantity\":0}", NAME_BLANK, "{\"name\":\"o1\",\"quantity\":0.5}");
        // with the name fixed, the quantity is the next error
        assertRejected(o, "{\"name\":\"o1b\",\"quantity\":0}", QUANTITY_NOT_POSITIVE, "{\"name\":\"o1b\",\"quantity\":0.5}");
    }

    @Test
    void adr007_order_badQuantityAndLongNote_onlyQuantity() throws Exception {
        Owner o = owner("Mom");
        String longNote = "x".repeat(201);
        assertRejected(o, fields("name", "o2", "quantity", -1, "note", longNote), QUANTITY_NOT_POSITIVE,
                fields("name", "o2", "quantity", 1, "note", "short"));
        // and the long note alone is the next error
        assertRejected(o, fields("name", "o3", "quantity", 1, "note", longNote), NOTE_TOO_LONG,
                fields("name", "o3", "quantity", 1, "note", "short"));
    }

    // --- wrong JSON types (ADR-005) ---

    /** Strings for numbers: a string, an empty or blank string, or a boolean for quantity → 400 without errors. */
    @Test
    void adr005_quantityStringEmptyBlankOrBoolean_400WithoutErrors() throws Exception {
        Owner o = owner("Mom");
        assertRejected(o, "{\"name\":\"j1\",\"quantity\":\"1.5\"}", BAD_REQUEST, "{\"name\":\"j1\",\"quantity\":1.5}");
        assertRejected(o, "{\"name\":\"j2\",\"quantity\":\"\"}", BAD_REQUEST, "{\"name\":\"j2\",\"quantity\":null}");
        assertRejected(o, "{\"name\":\"j3\",\"quantity\":\"  \"}", BAD_REQUEST, "{\"name\":\"j3\",\"quantity\":2}");
        assertRejected(o, "{\"name\":\"j4\",\"quantity\":true}", BAD_REQUEST, "{\"name\":\"j4\",\"quantity\":1}");
    }

    @Test
    void adr005_nameOrNoteNotAString_400WithoutErrors() throws Exception {
        Owner o = owner("Mom");
        assertRejected(o, "{\"name\":123}", BAD_REQUEST, "{\"name\":\"123\"}");
        assertRejected(o, "{\"name\":\"j5\",\"note\":true}", BAD_REQUEST, "{\"name\":\"j5\",\"note\":\"true\"}");
    }

    /** Only constant names, case-sensitive: unknown, lower-case and numeric values → 400 without errors. */
    @Test
    void adr005_unknownLowerCaseOrNumericEnums_400WithoutErrors() throws Exception {
        Owner o = owner("Mom");
        int i = 0;
        for (String unit : List.of("\"BOX\"", "\"pcs\"", "\"0\"", "0")) {
            String name = "u" + i++;
            assertRejected(o, "{\"name\":\"" + name + "\",\"unit\":" + unit + "}", BAD_REQUEST,
                    "{\"name\":\"" + name + "\",\"unit\":\"PCS\"}");
        }
        for (String category : List.of("\"TOYS\"", "\"other\"", "\"0\"", "0")) {
            String name = "c" + i++;
            assertRejected(o, "{\"name\":\"" + name + "\",\"category\":" + category + "}", BAD_REQUEST,
                    "{\"name\":\"" + name + "\",\"category\":\"OTHER\"}");
        }
        for (String choice : List.of("\"MERGE\"", "\"add_separate\"", "\"0\"", "0")) {
            String name = "s" + i++;
            assertRejected(o, "{\"name\":\"" + name + "\",\"onDuplicate\":" + choice + "}", BAD_REQUEST,
                    "{\"name\":\"" + name + "\",\"onDuplicate\":\"ADD_SEPARATE\"}");
        }
    }

    // --- validation before any query ---

    /** A non-member with an invalid body gets 400, not 404: validation runs before the locking query. */
    @Test
    void adr007_nonMemberInvalidBody_400_validBody404() throws Exception {
        Owner o = owner("Mom");
        TestUser outsider = newUser("Outsider");
        List<?> before = state(o.group());

        MvcResult invalid = addItem(outsider, o.group(), o.list(), "{\"name\":\" \"}")
                .andExpect(status().isBadRequest()).andReturn();
        MvcResult valid = addItem(outsider, o.group(), o.list(), nameJson("Milk"))
                .andExpect(status().isNotFound()).andReturn();

        JSONAssert.assertEquals(NAME_BLANK, body(invalid), true);
        JSONAssert.assertEquals(NOT_FOUND, body(valid), true);
        assertThat(state(o.group())).isEqualTo(before);
    }
}
