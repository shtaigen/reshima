package io.github.shtaigen.reshima.list;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Helpers for the history tests (ADR-007 History API, FR-18). Archived weeks come from the real weekly close
 * ({@link #runCloseAt}); items and their statuses are set through the API before the close.
 */
abstract class HistoryApiTest extends ListApiTest {

    /** The third Saturday 22:00 Jerusalem after a group created at {@code DEFAULT_NOW}. */
    static final Instant THIRD_CLOSE = Instant.parse("2026-12-26T20:00:00Z");

    static String archivedPath(Object groupId) {
        return "/api/groups/" + groupId + "/lists/archived";
    }

    static String weekPath(Object groupId, Object listId) {
        return "/api/groups/" + groupId + "/lists/" + listId;
    }

    MvcResult getWeeks(TestUser user, Object groupId) throws Exception {
        return mvc.perform(bearer(get(archivedPath(groupId)), user.token())).andReturn();
    }

    MvcResult getWeek(TestUser user, Object groupId, Object listId) throws Exception {
        return mvc.perform(bearer(get(weekPath(groupId, listId)), user.token())).andReturn();
    }

    /** Adds an item with a category through the API (201) as {@code user}; returns its id. */
    long addedItemIn(TestUser user, long groupId, long listId, String name, Category category) throws Exception {
        String body = addItem(user, groupId, listId, json(Map.of("name", name, "category", category.name())))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    void markBought(TestUser user, long groupId, long listId, long itemId) throws Exception {
        setStatus(user, groupId, listId, itemId, statusJson("BOUGHT")).andExpect(status().isOk());
    }

    /** Runs the real close at {@code now} and returns the group's new ACTIVE list. */
    long closeAt(long groupId, Instant now) {
        runCloseAt(now);
        return activeListId(groupId);
    }

    /** One element of the weeks array, built from the stored row, with the expected count. */
    Map<String, Object> summary(long listId, long notBoughtCount) {
        Map<String, Object> week = new LinkedHashMap<>();
        week.put("id", listId);
        week.put("startedAt", instant("select started_at from week_lists where id = ?", listId).toString());
        week.put("closesAt", instant("select closes_at from week_lists where id = ?", listId).toString());
        week.put("closedAt", instant("select closed_at from week_lists where id = ?", listId).toString());
        week.put("notBoughtCount", notBoughtCount);
        return week;
    }

    /** The weeks array in the given order; each argument pair is (listId, notBoughtCount). */
    String weeksJson(long... idAndCount) {
        List<Map<String, Object>> weeks = new ArrayList<>();
        for (int i = 0; i < idAndCount.length; i += 2) {
            weeks.add(summary(idAndCount[i], idAndCount[i + 1]));
        }
        return json(weeks);
    }

    /** One archived week, built from the stored rows; the items in the given order ({@link #itemJson}). */
    String weekJson(long listId, long... itemIds) {
        List<String> items = new ArrayList<>();
        for (long itemId : itemIds) {
            items.add(itemJson(itemId));
        }
        return """
                {"id":%d,"startedAt":"%s","closesAt":"%s","closedAt":"%s","items":[%s]}""".formatted(listId,
                instant("select started_at from week_lists where id = ?", listId),
                instant("select closes_at from week_lists where id = ?", listId),
                instant("select closed_at from week_lists where id = ?", listId),
                String.join(",", items));
    }

    /** An ARCHIVED list written directly (V1 checks: {@code closed_at} set, {@code closes_at > started_at}). */
    long insertArchived(long groupId, Instant startedAt, Instant closesAt, Instant closedAt) {
        Long id = jdbc.queryForObject("""
                insert into week_lists (group_id, status, started_at, closes_at, closed_at, revision)
                values (?, 'ARCHIVED', ?, ?, ?, 0) returning id
                """, Long.class, groupId, Timestamp.from(startedAt), Timestamp.from(closesAt),
                Timestamp.from(closedAt));
        return id == null ? 0 : id;
    }
}
