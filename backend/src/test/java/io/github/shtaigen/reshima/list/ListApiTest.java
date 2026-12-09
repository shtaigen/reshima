package io.github.shtaigen.reshima.list;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import io.github.shtaigen.reshima.support.DataApiTest;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Helpers for the lists and items API tests (ADR-007). Items and archived lists can be written directly in SQL,
 * respecting the V1 checks; the weekly close job's own tests run the real job ({@link #runCloseAt}).
 */
abstract class ListApiTest extends DataApiTest {

    static final String LIST_ARCHIVED = """
            {"title":"Conflict","status":409,"detail":"This week's list is closed.","code":"LIST_ARCHIVED"}""";

    static final String STALE_VERSION = """
            {"title":"Conflict","status":409,"detail":"The item has changed since it was loaded.",\
            "code":"STALE_VERSION"}""";

    static final String METHOD_NOT_ALLOWED = """
            {"title":"Method Not Allowed","status":405,"detail":"Method not allowed."}""";

    /** The 409 {@code DUPLICATE} body with {@code duplicate} = the item as the list returns it. */
    static String duplicateBody(String itemJson) {
        return """
                {"title":"Conflict","status":409,"detail":"An item with this name is already on the list.",\
                "code":"DUPLICATE","duplicate":%s}""".formatted(itemJson);
    }

    /** 400 with one {@code errors} entry. */
    static String invalid(String field, String message) {
        return """
                {"title":"Bad Request","status":400,"detail":"The request is invalid.",\
                "errors":[{"field":"%s","message":"%s"}]}""".formatted(field, message);
    }

    /** A user with a group of their own; the user is its ADMIN, and the group has its first ACTIVE list. */
    record Owner(TestUser user, long group, long list) {
    }

    Owner owner(String name) throws Exception {
        TestUser user = newUser(name);
        long group = createGroup(user, name + "'s family");
        return new Owner(user, group, activeListId(group));
    }

    long activeListId(long groupId) {
        Long id = jdbc.queryForObject("select id from week_lists where group_id = ? and status = 'ACTIVE'",
                Long.class, groupId);
        return id == null ? 0 : id;
    }

    // --- requests ---

    ResultActions getActive(TestUser user, long groupId) throws Exception {
        return mvc.perform(bearer(get("/api/groups/" + groupId + "/lists/active"), user.token()));
    }

    MockHttpServletRequestBuilder addItemRequest(TestUser user, long groupId, long listId, String jsonBody) {
        return bearer(post("/api/groups/" + groupId + "/lists/" + listId + "/items"), user.token())
                .contentType(MediaType.APPLICATION_JSON).content(jsonBody);
    }

    ResultActions addItem(TestUser user, long groupId, long listId, String jsonBody) throws Exception {
        return mvc.perform(addItemRequest(user, groupId, listId, jsonBody));
    }

    ResultActions addItem(Owner o, String jsonBody) throws Exception {
        return addItem(o.user(), o.group(), o.list(), jsonBody);
    }

    static String nameJson(String name) {
        return json(Map.of("name", name));
    }

    /** Adds an item through the API (201) and returns its id. */
    long addedItem(Owner o, String name) throws Exception {
        String body = addItem(o, nameJson(name)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    MockHttpServletRequestBuilder changeQuantityRequest(TestUser user, long groupId, long listId, long itemId,
                                                        String jsonBody) {
        return bearer(post(itemPath(groupId, listId, itemId) + "/quantity"), user.token())
                .contentType(MediaType.APPLICATION_JSON).content(jsonBody);
    }

    ResultActions changeQuantity(TestUser user, long groupId, long listId, long itemId, String jsonBody)
            throws Exception {
        return mvc.perform(changeQuantityRequest(user, groupId, listId, itemId, jsonBody));
    }

    ResultActions changeQuantity(Owner o, long itemId, String jsonBody) throws Exception {
        return changeQuantity(o.user(), o.group(), o.list(), itemId, jsonBody);
    }

    MockHttpServletRequestBuilder setStatusRequest(TestUser user, long groupId, long listId, long itemId,
                                                   String jsonBody) {
        return bearer(put(itemPath(groupId, listId, itemId) + "/status"), user.token())
                .contentType(MediaType.APPLICATION_JSON).content(jsonBody);
    }

    ResultActions setStatus(TestUser user, long groupId, long listId, long itemId, String jsonBody)
            throws Exception {
        return mvc.perform(setStatusRequest(user, groupId, listId, itemId, jsonBody));
    }

    ResultActions setStatus(Owner o, long itemId, String jsonBody) throws Exception {
        return setStatus(o.user(), o.group(), o.list(), itemId, jsonBody);
    }

    /** Adds an item through the API as {@code user} (201), so {@code added_by} = that user; returns its id. */
    long addedItemBy(TestUser user, long groupId, long listId, String name) throws Exception {
        String body = addItem(user, groupId, listId, nameJson(name)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    MockHttpServletRequestBuilder editRequest(TestUser user, long groupId, long listId, long itemId,
                                              String jsonBody) {
        return bearer(put(itemPath(groupId, listId, itemId)), user.token())
                .contentType(MediaType.APPLICATION_JSON).content(jsonBody);
    }

    ResultActions edit(TestUser user, long groupId, long listId, long itemId, String jsonBody) throws Exception {
        return mvc.perform(editRequest(user, groupId, listId, itemId, jsonBody));
    }

    ResultActions edit(Owner o, long itemId, String jsonBody) throws Exception {
        return edit(o.user(), o.group(), o.list(), itemId, jsonBody);
    }

    MockHttpServletRequestBuilder deleteRequest(TestUser user, long groupId, long listId, long itemId) {
        return bearer(delete(itemPath(groupId, listId, itemId)), user.token());
    }

    ResultActions deleteItem(TestUser user, long groupId, long listId, long itemId) throws Exception {
        return mvc.perform(deleteRequest(user, groupId, listId, itemId));
    }

    ResultActions deleteItem(Owner o, long itemId) throws Exception {
        return deleteItem(o.user(), o.group(), o.list(), itemId);
    }

    /**
     * The edit body as a mutable map in field order; a null value is written as JSON {@code null}, and a field
     * removed from the map is missing. {@code version} may be any JSON value ({@code 1.5}, {@code "1"}, ...).
     */
    static Map<String, Object> editFields(String name, String unit, String category, String note, Object version) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("name", name);
        fields.put("unit", unit);
        fields.put("category", category);
        fields.put("note", note);
        fields.put("version", version);
        return fields;
    }

    static String editJson(String name, String unit, String category, String note, Object version) {
        return json(editFields(name, unit, category, note, version));
    }

    /** The edit body with the values an added {@code name} has by default (PCS, OTHER, no note). */
    static String sameValuesJson(String name, long version) {
        return editJson(name, "PCS", "OTHER", null, version);
    }

    static String itemPath(long groupId, long listId, long itemId) {
        return "/api/groups/" + groupId + "/lists/" + listId + "/items/" + itemId;
    }

    /** {@code {"delta":<number>}} with the number exactly as written ({@code 1e2}, {@code -0}, {@code 0.500}). */
    static String deltaJson(String numberText) {
        return "{\"delta\":" + numberText + "}";
    }

    static String statusJson(String status) {
        return "{\"status\":\"" + status + "\"}";
    }

    // --- direct SQL ---

    /** A NEEDED or BOUGHT item written directly; a BOUGHT item gets {@code bought_*} (V1 checks). */
    long insertItem(long listId, String name, String nameNormalized, ItemStatus status, Category category,
                    Instant createdAt, Long addedBy, String addedByName) {
        boolean bought = status == ItemStatus.BOUGHT;
        Long id = jdbc.queryForObject("""
                insert into items (list_id, name, name_normalized, quantity, unit, category, note, status,
                                   added_by, added_by_name, created_at, bought_by, bought_by_name, bought_at,
                                   updated_at, version)
                values (?, ?, ?, 1, 'PCS', ?, null, ?, ?, ?, ?, ?, ?, ?, ?, 0)
                returning id
                """, Long.class, listId, name, nameNormalized, category.name(), status.name(), addedBy, addedByName,
                Timestamp.from(createdAt), bought ? addedBy : null, bought ? addedByName : null,
                bought ? Timestamp.from(createdAt.plusSeconds(60)) : null,
                Timestamp.from(bought ? createdAt.plusSeconds(60) : createdAt));
        return id == null ? 0 : id;
    }

    long insertItem(long listId, String name, ItemStatus status, Category category, Instant createdAt) {
        return insertItem(listId, name, ItemName.normalize(name), status, category, createdAt, null, "Mom");
    }

    /** The weekly close done by hand: the list ARCHIVED with {@code closed_at}, and a new empty ACTIVE list. */
    long archiveAndStartNew(long groupId, long listId, Instant closedAt) {
        jdbc.update("update week_lists set status = 'ARCHIVED', closed_at = ? where id = ?",
                Timestamp.from(closedAt), listId);
        Long id = jdbc.queryForObject("""
                insert into week_lists (group_id, status, started_at, closes_at, revision)
                values (?, 'ACTIVE', ?, ?, 0) returning id
                """, Long.class, groupId, Timestamp.from(closedAt), Timestamp.from(closedAt.plusSeconds(7 * 86400)));
        return id == null ? 0 : id;
    }

    // --- the weekly close job (ADR-011) ---

    @Autowired
    WeeklyCloseJob closeJob;

    /**
     * One run of the weekly close at {@code now}: the clock is set, then {@link WeeklyCloseJob#run()} is called
     * on this thread (scheduling is off in tests). The run also closes due lists left by other test classes.
     */
    void runCloseAt(Instant now) {
        CLOCK.set(now);
        closeJob.run();
    }

    Map<String, Object> listRow(long listId) {
        return jdbc.queryForMap("select * from week_lists where id = ?", listId);
    }

    Instant closesAt(long listId) {
        return instant("select closes_at from week_lists where id = ?", listId);
    }

    String listStatus(long listId) {
        return jdbc.queryForObject("select status from week_lists where id = ?", String.class, listId);
    }

    long revision(long listId) {
        Long revision = jdbc.queryForObject("select revision from week_lists where id = ?", Long.class, listId);
        return revision == null ? -1 : revision;
    }

    /** The quantity set directly (within {@code ck_items_quantity_range}). */
    void setQuantity(long itemId, String value) {
        jdbc.update("update items set quantity = ?::numeric where id = ?", value, itemId);
    }

    /** IT-02 done directly: BOUGHT by {@code buyer} at {@code at} (V1 checks). */
    void markBoughtInSql(long itemId, TestUser buyer, Instant at) {
        jdbc.update("""
                update items set status = 'BOUGHT', bought_by = ?, bought_by_name = ?, bought_at = ?, updated_at = ?
                where id = ?
                """, buyer.id(), buyer.displayName(), Timestamp.from(at), Timestamp.from(at), itemId);
    }

    /**
     * The row version's {@code xmin}: every {@code UPDATE} creates a new row version with a new {@code xmin},
     * even with the same values; a row lock alone does not change it. For "nothing written".
     */
    String xmin(String table, long id) {
        String sql = switch (table) {
            case "items" -> "select xmin::text from items where id = ?";
            case "week_lists" -> "select xmin::text from week_lists where id = ?";
            default -> throw new IllegalArgumentException(table);
        };
        return jdbc.queryForObject(sql, String.class, id);
    }

    long version(long itemId) {
        Long version = jdbc.queryForObject("select version from items where id = ?", Long.class, itemId);
        return version == null ? -1 : version;
    }

    Map<String, Object> itemRow(long itemId) {
        return jdbc.queryForMap("select * from items where id = ?", itemId);
    }

    BigDecimal quantity(long itemId) {
        return jdbc.queryForObject("select quantity from items where id = ?", BigDecimal.class, itemId);
    }

    int itemCount(long listId) {
        return count("select count(*) from items where list_id = ?", listId);
    }

    List<Map<String, Object>> itemRows(long listId) {
        return jdbc.queryForList("select * from items where list_id = ? order by id", listId);
    }

    /** The item as ADR-007 {@code item}, built from its database row; for STRICT comparison with responses. */
    String itemJson(long itemId) {
        Map<String, Object> row = jdbc.queryForMap("select * from items where id = ?", itemId);
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", row.get("id"));
        item.put("name", row.get("name"));
        item.put("quantity", (BigDecimal) row.get("quantity"));
        item.put("unit", row.get("unit"));
        item.put("category", row.get("category"));
        item.put("note", row.get("note"));
        item.put("status", row.get("status"));
        item.put("addedById", row.get("added_by"));
        item.put("addedByName", row.get("added_by_name"));
        item.put("createdAt", instantText(row.get("created_at")));
        item.put("boughtById", row.get("bought_by"));
        item.put("boughtByName", row.get("bought_by_name"));
        item.put("boughtAt", instantText(row.get("bought_at")));
        item.put("updatedAt", instantText(row.get("updated_at")));
        item.put("version", row.get("version"));
        return json(item);
    }

    private static String instantText(Object value) {
        return switch (value) {
            case null -> null;
            case Timestamp timestamp -> timestamp.toInstant().toString();
            case OffsetDateTime time -> time.toInstant().toString();
            default -> throw new IllegalArgumentException(value.getClass().getName());
        };
    }
}
