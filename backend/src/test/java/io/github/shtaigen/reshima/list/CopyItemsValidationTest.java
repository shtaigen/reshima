package io.github.shtaigen.reshima.list;

import static io.github.shtaigen.reshima.list.WeeklyCloseJobTest.FIRST_CLOSE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The copy's 400s and 401 (ADR-007 Copy API, ADR-005): the {@code itemIds} field checks in their order, before any
 * query; missing, null and wrong JSON types without {@code errors}; non-numeric ids in the path; no token. Each
 * case leaves the target unchanged, and the same request without that cause passes.
 */
class CopyItemsValidationTest extends CopyApiTest {

    /** An archived week with Milk and Bread and an empty ACTIVE list. */
    record Fixture(Owner o, long week, long active, long milk, long bread) {
    }

    Fixture fixture() throws Exception {
        Owner o = owner("Mom");
        long milk = addedItem(o, "Milk");
        long bread = addedItem(o, "Bread");
        long active = closeAt(o.group(), FIRST_CLOSE);
        return new Fixture(o, o.list(), active, milk, bread);
    }

    MvcResult copy(Fixture f, String jsonBody) throws Exception {
        return copy(f.o().user(), f.o().group(), f.active(), jsonBody);
    }

    void assertRejected(Fixture f, MvcResult result, String expectedBody, List<Map<String, Object>> before)
            throws Exception {
        assertStatus(result, 400, expectedBody);
        assertThat(snapshot(f.active())).isEqualTo(before);
    }

    @Test
    void fr19_itemIdsEmpty_400_mustNotBeEmpty() throws Exception {
        Fixture f = fixture();
        var before = snapshot(f.active());

        assertRejected(f, copy(f, copyJsonRaw(Long.toString(f.week()), "[]")),
                invalid("itemIds", "must not be empty"), before);
        assertThat(copy(f, copyJson(f.week(), f.milk())).getResponse().getStatus()).isEqualTo(200);
    }

    /** 501 ids → 400; 500 distinct ids pass the field check and fail later (404: not items of the week). */
    @Test
    void fr19_501Ids_400_mustContainAtMost500_500PassTheCheck() throws Exception {
        Fixture f = fixture();
        var before = snapshot(f.active());
        long[] ids501 = LongStream.rangeClosed(1, 501).map(i -> -i).toArray();
        long[] ids500 = LongStream.rangeClosed(1, 500).map(i -> -i).toArray();

        assertRejected(f, copy(f, copyJson(f.week(), ids501)),
                invalid("itemIds", "must contain at most 500 ids"), before);
        assertStatus(copy(f, copyJson(f.week(), ids500)), 404, NOT_FOUND);
        assertThat(snapshot(f.active())).isEqualTo(before);
    }

    @Test
    void fr19_repeatedId_400_mustNotRepeatAnId() throws Exception {
        Fixture f = fixture();
        var before = snapshot(f.active());

        assertRejected(f, copy(f, copyJson(f.week(), f.milk(), f.bread(), f.milk())),
                invalid("itemIds", "must not repeat an id"), before);
        assertThat(copy(f, copyJson(f.week(), f.milk(), f.bread())).getResponse().getStatus()).isEqualTo(200);
    }

    /** Order inside the field: more than 500 before a repeat. */
    @Test
    void fr19_501IdsWithARepeat_400_atMost500First() throws Exception {
        Fixture f = fixture();
        var before = snapshot(f.active());
        long[] ids = LongStream.rangeClosed(1, 501).map(i -> i == 501 ? f.milk() : -i).toArray();
        ids[0] = f.milk();

        assertRejected(f, copy(f, copyJson(f.week(), ids)), invalid("itemIds", "must contain at most 500 ids"),
                before);
    }

    /** Field checks come before any query: a non-member and a missing source still get the 400. */
    @Test
    void fr19_fieldChecksBeforeMembershipAndSource() throws Exception {
        Fixture f = fixture();
        TestUser outsider = newUser("Outsider");
        var before = snapshot(f.active());

        assertRejected(f, copy(outsider, f.o().group(), f.active(), copyJsonRaw(Long.toString(f.week()), "[]")),
                invalid("itemIds", "must not be empty"), before);
        assertRejected(f, copy(f, copyJson(Long.MAX_VALUE, f.milk(), f.milk())),
                invalid("itemIds", "must not repeat an id"), before);
        assertStatus(copy(outsider, f.o().group(), f.active(), copyJson(f.week(), f.milk())), 404, NOT_FOUND);
    }

    /**
     * Missing, null and wrong JSON types → 400 without {@code errors} (ADR-005). {@code [null]} with a
     * {@code long[]} pins Jackson's {@code FAIL_ON_NULL_FOR_PRIMITIVES}.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "{\"itemIds\":[%2$d]}",
            "{\"sourceListId\":null,\"itemIds\":[%2$d]}",
            "{\"sourceListId\":%1$d}",
            "{\"sourceListId\":%1$d,\"itemIds\":null}",
            "{\"sourceListId\":%1$d,\"itemIds\":[null]}",
            "{\"sourceListId\":%1$d,\"itemIds\":[%2$d,null]}",
            "{\"sourceListId\":%1$d,\"itemIds\":[1.5]}",
            "{\"sourceListId\":%1$d,\"itemIds\":[1e2]}",
            "{\"sourceListId\":%1$d,\"itemIds\":[%2$d.0]}",
            "{\"sourceListId\":%1$d,\"itemIds\":[\"%2$d\"]}",
            "{\"sourceListId\":%1$d,\"itemIds\":[true]}",
            "{\"sourceListId\":%1$d,\"itemIds\":%2$d}",
            "{\"sourceListId\":%1$d,\"itemIds\":{}}",
            "{\"sourceListId\":%1$d,\"itemIds\":[9223372036854775808]}",
            "{\"sourceListId\":\"%1$d\",\"itemIds\":[%2$d]}",
            "{\"sourceListId\":%1$d.5,\"itemIds\":[%2$d]}",
            "{\"sourceListId\":true,\"itemIds\":[%2$d]}",
            "",
            "[]"})
    void adr005_missingNullOrWrongType_400WithoutErrors(String template) throws Exception {
        Fixture f = fixture();
        var before = snapshot(f.active());

        MvcResult result = copy(f, template.formatted(f.week(), f.milk()));

        assertRejected(f, result, BAD_REQUEST, before);
        assertThat(copy(f, copyJson(f.week(), f.milk())).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void adr005_nonNumericGroupOrListId_400() throws Exception {
        Fixture f = fixture();
        var before = snapshot(f.active());
        String body = copyJson(f.week(), f.milk());

        assertRejected(f, copy(f.o().user(), "abc", f.active(), body), BAD_REQUEST, before);
        assertRejected(f, copy(f.o().user(), f.o().group(), "abc", body), BAD_REQUEST, before);
        assertThat(copy(f.o().user(), f.o().group(), f.active(), body).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void adr006_noToken_401() throws Exception {
        Fixture f = fixture();
        var before = snapshot(f.active());

        MvcResult result = mvc.perform(post(copyPath(f.o().group(), f.active()))
                .contentType(MediaType.APPLICATION_JSON).content(copyJson(f.week(), f.milk()))).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(401);
        JSONAssert.assertEquals("""
                {"title":"Unauthorized","status":401,"detail":"Authentication is required."}""", body(result), true);
        assertThat(snapshot(f.active())).isEqualTo(before);
    }
}
