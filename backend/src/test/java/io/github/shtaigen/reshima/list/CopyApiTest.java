package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Helpers for the copy tests (ADR-007 Copy API, FR-19). Source weeks come from the real weekly close
 * ({@link #closeAt}); items, quantities, units and statuses are set through the API before the close.
 */
abstract class CopyApiTest extends HistoryApiTest {

    static String copyPath(Object groupId, Object listId) {
        return "/api/groups/" + groupId + "/lists/" + listId + "/copy";
    }

    MockHttpServletRequestBuilder copyRequest(TestUser user, Object groupId, Object listId, String jsonBody) {
        return bearer(post(copyPath(groupId, listId)), user.token())
                .contentType(MediaType.APPLICATION_JSON).content(jsonBody);
    }

    MvcResult copy(TestUser user, Object groupId, Object listId, String jsonBody) throws Exception {
        return mvc.perform(copyRequest(user, groupId, listId, jsonBody)).andReturn();
    }

    MvcResult copy(Owner o, long sourceListId, long... itemIds) throws Exception {
        return copy(o.user(), o.group(), activeListId(o.group()), copyJson(sourceListId, itemIds));
    }

    /** The body with both values written as raw JSON text ({@code null}, {@code "5"}, {@code [1.5]}, ...). */
    static String copyJsonRaw(String sourceListId, String itemIds) {
        return "{\"sourceListId\":" + sourceListId + ",\"itemIds\":" + itemIds + "}";
    }

    static String copyJson(long sourceListId, long... itemIds) {
        return copyJsonRaw(Long.toString(sourceListId), ids(itemIds));
    }

    static String ids(long... itemIds) {
        return LongStream.of(itemIds).mapToObj(Long::toString).collect(Collectors.joining(",", "[", "]"));
    }

    /** Adds an item with every value through the API (201) as {@code user}; separate even if a duplicate exists. */
    long addedWith(TestUser user, long groupId, long listId, String name, String quantity, Unit unit,
                   Category category, String note) throws Exception {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("name", name);
        fields.put("quantity", new BigDecimal(quantity));
        fields.put("unit", unit.name());
        fields.put("category", category.name());
        fields.put("note", note);
        fields.put("onDuplicate", "ADD_SEPARATE");
        String body = addItem(user, groupId, listId, json(fields))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    long added(Owner o, String name, String quantity, Unit unit) throws Exception {
        return addedWith(o.user(), o.group(), activeListId(o.group()), name, quantity, unit, Category.OTHER, null);
    }

    /** The expected 200 body, built from the stored rows (STRICT comparison). */
    String responseJson(List<Long> created, List<Long> increased) {
        return "{\"created\":[" + items(created) + "],\"increased\":[" + items(increased) + "]}";
    }

    private String items(List<Long> ids) {
        List<String> items = new ArrayList<>();
        for (long id : ids) {
            items.add(itemJson(id));
        }
        return String.join(",", items);
    }

    /** The ids of the response's {@code created} (or {@code increased}) array, in order. */
    static List<Long> responseIds(MvcResult result, String array) {
        assertThat(result.getResponse().getStatus()).as(body(result)).isEqualTo(200);
        List<Number> ids = JsonPath.read(body(result), "$." + array + "[*].id");
        return ids.stream().map(Number::longValue).toList();
    }

    void assertCopied(MvcResult result, List<Long> created, List<Long> increased) throws Exception {
        assertThat(result.getResponse().getStatus()).as(body(result)).isEqualTo(200);
        JSONAssert.assertEquals(responseJson(created, increased), body(result), true);
    }

    /**
     * Everything a copy could write into a list: the list row with its {@code xmin} (an {@code UPDATE} gives a new
     * {@code xmin} even with the same values; a row lock does not) and every item row with its {@code xmin}.
     */
    List<Map<String, Object>> snapshot(long listId) {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.addAll(jdbc.queryForList("select l.*, l.xmin::text as row_xmin from week_lists l where l.id = ?",
                listId));
        rows.addAll(jdbc.queryForList(
                "select i.*, i.xmin::text as row_xmin from items i where i.list_id = ? order by i.id", listId));
        return rows;
    }

    void assertStatus(MvcResult result, int status, String expectedBody) throws Exception {
        assertThat(result.getResponse().getStatus()).as(body(result)).isEqualTo(status);
        JSONAssert.assertEquals(expectedBody, body(result), true);
    }
}
