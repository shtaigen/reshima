package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.shtaigen.reshima.group.Role;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Validation of the FR-14 edit (ADR-007, ADR-005), before any database query: {@code name} and {@code note}
 * with the add's checks and messages (BR-04); a missing or null {@code unit}, {@code category} or
 * {@code version}, an unknown enum value and a {@code version} that is not a JSON integer → 400 without
 * {@code errors}. Every case: nothing written, and the request with only that cause fixed → 200.
 */
class EditItemValidationTest extends ListApiTest {

    static final String VALID = editJson("bread", "PCS", "OTHER", null, 0);

    /** {@code body} → 400 with {@code expected}; nothing written; then the valid edit → 200. */
    void assertInvalid(String body, String expected) throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");
        List<?> before = state(o.group());
        String itemXmin = xmin("items", item);
        String listXmin = xmin("week_lists", o.list());

        MvcResult result = edit(o, item, body).andExpect(status().isBadRequest()).andReturn();

        JSONAssert.assertEquals(expected, body(result), true);
        assertThat(state(o.group())).isEqualTo(before);
        assertThat(xmin("items", item)).isEqualTo(itemXmin);
        assertThat(xmin("week_lists", o.list())).isEqualTo(listXmin);
        edit(o, item, VALID).andExpect(status().isOk());
    }

    static String withField(String field, Object value) {
        Map<String, Object> fields = editFields("bread", "PCS", "OTHER", null, 0);
        fields.put(field, value);
        return json(fields);
    }

    static String without(String field) {
        Map<String, Object> fields = editFields("bread", "PCS", "OTHER", null, 0);
        fields.remove(field);
        return json(fields);
    }

    /** {@code VALID} with the {@code version} value written as raw JSON text. */
    static String withVersionText(String jsonValue) {
        return VALID.replace("\"version\":0", "\"version\":" + jsonValue);
    }

    @Test
    void br04_name_blankMissingNullTooLongNul_theAddsMessages() throws Exception {
        assertInvalid(withField("name", "   "), invalid("name", "must not be blank"));
        assertInvalid(withField("name", null), invalid("name", "must not be blank"));
        assertInvalid(without("name"), invalid("name", "must not be blank"));
        assertInvalid(withField("name", "x".repeat(101)), invalid("name", "must be at most 100 characters"));
        assertInvalid(withField("name", "mi\u0000lk"), invalid("name", "must not contain NUL characters"));
    }

    /** 100 code points (with surrogate pairs) are valid, as in the add. */
    @Test
    void br04_name_100CodePoints_valid() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");

        edit(o, item, withField("name", "🥛".repeat(100))).andExpect(status().isOk());
    }

    @Test
    void br04_note_tooLongNul_theAddsMessages_nameFirst() throws Exception {
        assertInvalid(withField("note", "x".repeat(201)), invalid("note", "must be at most 200 characters"));
        assertInvalid(withField("note", "a\u0000b"), invalid("note", "must not contain NUL characters"));
        Map<String, Object> both = editFields("", "PCS", "OTHER", "x".repeat(201), 0);
        assertInvalid(json(both), invalid("name", "must not be blank"));
    }

    @Test
    void adr007_unitCategoryVersion_missingOrNull_400WithoutErrors() throws Exception {
        for (String field : List.of("unit", "category", "version")) {
            assertInvalid(without(field), BAD_REQUEST);
            assertInvalid(withField(field, null), BAD_REQUEST);
        }
    }

    /** Unknown and lower-case constants, and numbers for enums, are 400 without {@code errors} (ADR-005). */
    @Test
    void adr005_unknownUnitOrCategory_400WithoutErrors() throws Exception {
        assertInvalid(withField("unit", "LITRE"), BAD_REQUEST);
        assertInvalid(withField("unit", "pcs"), BAD_REQUEST);
        assertInvalid(withField("unit", 0), BAD_REQUEST);
        assertInvalid(withField("unit", "0"), BAD_REQUEST);
        assertInvalid(withField("category", "FRUIT"), BAD_REQUEST);
        assertInvalid(withField("category", "other"), BAD_REQUEST);
    }

    /** {@code version} must be a JSON integer: a float, a string, an empty string or a boolean → 400 (ADR-005). */
    @Test
    void adr005_versionNotAJsonInteger_400WithoutErrors() throws Exception {
        for (String text : List.of("1.5", "1.0", "\"1\"", "\"0\"", "\"\"", "\" \"", "true", "false", "[0]", "{}")) {
            assertInvalid(withVersionText(text), BAD_REQUEST);
        }
    }

    /** An empty body and a body that is not JSON → 400 without {@code errors}. */
    @Test
    void adr005_emptyOrUnreadableBody_400() throws Exception {
        assertInvalid("", BAD_REQUEST);
        assertInvalid("{", BAD_REQUEST);
        assertInvalid("{}", BAD_REQUEST);
    }

    /** Field checks before any query: a non-member with an invalid body → 400; with a valid body → 404. */
    @Test
    void adr007_nonMemberInvalidBody_400_validBody404() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");
        TestUser outsider = newUser("Outsider");
        List<?> before = state(o.group());

        MvcResult invalidName = edit(outsider, o.group(), o.list(), item, withField("name", " "))
                .andExpect(status().isBadRequest()).andReturn();
        MvcResult missingVersion = edit(outsider, o.group(), o.list(), item, without("version"))
                .andExpect(status().isBadRequest()).andReturn();
        MvcResult valid = edit(outsider, o.group(), o.list(), item, VALID)
                .andExpect(status().isNotFound()).andReturn();

        JSONAssert.assertEquals(invalid("name", "must not be blank"), body(invalidName), true);
        JSONAssert.assertEquals(BAD_REQUEST, body(missingVersion), true);
        JSONAssert.assertEquals(NOT_FOUND, body(valid), true);
        assertThat(state(o.group())).isEqualTo(before);

        addMember(o.group(), outsider, Role.ADMIN, DEFAULT_NOW);
        edit(outsider, o.group(), o.list(), item, VALID).andExpect(status().isOk());
    }
}
