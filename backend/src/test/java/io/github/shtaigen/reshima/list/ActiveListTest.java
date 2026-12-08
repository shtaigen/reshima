package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import io.github.shtaigen.reshima.group.Role;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.test.web.servlet.MvcResult;

/** FR-12: {@code GET /api/groups/{groupId}/lists/active} (ADR-007; NFR-05, BR-01, BR-08). */
class ActiveListTest extends ListApiTest {

    String activeJson(long listId, String itemsJson) {
        Instant startedAt = instant("select started_at from week_lists where id = ?", listId);
        Instant closesAt = instant("select closes_at from week_lists where id = ?", listId);
        return """
                {"id":%d,"startedAt":"%s","closesAt":"%s","revision":%d,"items":%s}"""
                .formatted(listId, startedAt, closesAt, revision(listId), itemsJson);
    }

    @Test
    void fr12_newGroup_emptyActiveList_fieldsExactly() throws Exception {
        Owner o = owner("Mom");

        MvcResult result = getActive(o.user(), o.group()).andExpect(status().isOk()).andReturn();

        // DEFAULT_NOW is Tuesday 2026-12-08 10:00Z; the next Saturday 22:00 Asia/Jerusalem (UTC+2) is 20:00Z.
        JSONAssert.assertEquals("""
                {"id":%d,"startedAt":"2026-12-08T10:00:00Z","closesAt":"2026-12-12T20:00:00Z","revision":0,\
                "items":[]}""".formatted(o.list()), body(result), true);
    }

    /** NFR-05 across categories and statuses; items inserted directly in a shuffled order. */
    @Test
    void nfr05_itemsOrderedByCategoryThenNeededBeforeBoughtThenCreatedAtThenId() throws Exception {
        Owner o = owner("Mom");
        long otherBought = insertItem(o.list(), "Soap", ItemStatus.BOUGHT, Category.OTHER, DEFAULT_NOW);
        long dairyNeededLate = insertItem(o.list(), "Milk", ItemStatus.NEEDED, Category.DAIRY_EGGS, DEFAULT_NOW.plusSeconds(9));
        long produceBought = insertItem(o.list(), "Apples", ItemStatus.BOUGHT, Category.PRODUCE, DEFAULT_NOW);
        long eggs = insertItem(o.list(), "Eggs", ItemStatus.NEEDED, Category.DAIRY_EGGS, DEFAULT_NOW);
        long otherNeeded = insertItem(o.list(), "Batteries", ItemStatus.NEEDED, Category.OTHER, DEFAULT_NOW.plusSeconds(5));
        long produceNeeded = insertItem(o.list(), "Bananas", ItemStatus.NEEDED, Category.PRODUCE, DEFAULT_NOW.plusSeconds(3));
        long dairyBought = insertItem(o.list(), "Cheese", ItemStatus.BOUGHT, Category.DAIRY_EGGS, DEFAULT_NOW.minusSeconds(9));
        // The same created_at as Eggs: the tie is ordered by id, so Eggs (inserted first) comes first.
        long yogurt = insertItem(o.list(), "Yogurt", ItemStatus.NEEDED, Category.DAIRY_EGGS, DEFAULT_NOW);

        List<Long> expected = List.of(produceNeeded, produceBought, eggs, yogurt, dairyNeededLate,
                dairyBought, otherNeeded, otherBought);
        String body = body(getActive(o.user(), o.group()).andExpect(status().isOk()).andReturn());

        List<Number> ids = JsonPath.read(body, "$.items[*].id");
        assertThat(ids.stream().map(Number::longValue).toList()).containsExactlyElementsOf(expected);
        List<String> items = new ArrayList<>();
        expected.forEach(id -> items.add(itemJson(id)));
        JSONAssert.assertEquals(activeJson(o.list(), "[" + String.join(",", items) + "]"), body, true);
    }

    @Test
    void fr12_boughtItem_showsBoughtByIdNameAndAt_quantityWithScale2() throws Exception {
        Owner o = owner("Mom");
        long item = insertItem(o.list(), "Milk", "milk", ItemStatus.BOUGHT, Category.DAIRY_EGGS, DEFAULT_NOW,
                o.user().id(), "Mom");

        String body = body(getActive(o.user(), o.group()).andExpect(status().isOk()).andReturn());

        JSONAssert.assertEquals(activeJson(o.list(), "[" + itemJson(item) + "]"), body, true);
        assertThat(body).contains("\"boughtById\":" + o.user().id(), "\"boughtByName\":\"Mom\"",
                "\"boughtAt\":\"2026-12-08T10:01:00Z\"");
        // numeric(6,2): the stored 1 comes back with scale 2 and is written as 1.00 (ADR-007).
        assertThat(body).contains("\"quantity\":1.00");
    }

    /** BR-08: the author's account is deleted: {@code addedById} null, {@code addedByName} kept. */
    @Test
    void br08_deletedAuthor_addedByIdNull_addedByNameKept() throws Exception {
        Owner o = owner("Mom");
        TestUser dad = newUser("Dad");
        addMember(o.group(), dad, Role.MEMBER, DEFAULT_NOW);
        long item = insertItem(o.list(), "Milk", "milk", ItemStatus.NEEDED, Category.DAIRY_EGGS, DEFAULT_NOW,
                dad.id(), "Dad");
        jdbc.update("delete from users where id = ?", dad.id());

        String body = body(getActive(o.user(), o.group()).andExpect(status().isOk()).andReturn());

        assertThat((Object) JsonPath.read(body, "$.items[0].addedById")).isNull();
        assertThat((String) JsonPath.read(body, "$.items[0].addedByName")).isEqualTo("Dad");
        JSONAssert.assertEquals(activeJson(o.list(), "[" + itemJson(item) + "]"), body, true);
    }

    /** Only the ACTIVE list: archived lists of the group and their items are never returned. */
    @Test
    void fr12_archivedListsOfTheGroup_neverReturned() throws Exception {
        Owner o = owner("Mom");
        insertItem(o.list(), "Old milk", ItemStatus.NEEDED, Category.DAIRY_EGGS, DEFAULT_NOW);
        long newList = archiveAndStartNew(o.group(), o.list(), DEFAULT_NOW.plusSeconds(60));
        long fresh = insertItem(newList, "New bread", ItemStatus.NEEDED, Category.BAKERY, DEFAULT_NOW.plusSeconds(120));

        String body = body(getActive(o.user(), o.group()).andExpect(status().isOk()).andReturn());

        JSONAssert.assertEquals(activeJson(newList, "[" + itemJson(fresh) + "]"), body, true);
    }

    /** BR-01: a non-member and a missing group get the same 404 body; a member of the group gets 200. */
    @Test
    void br01_nonMemberAndMissingGroup_same404_memberGets200() throws Exception {
        Owner o = owner("Mom");
        insertItem(o.list(), "Milk", ItemStatus.NEEDED, Category.DAIRY_EGGS, DEFAULT_NOW);
        TestUser outsider = newUser("Outsider");
        long missing = o.group() + 1_000_000;

        MvcResult nonMember = getActive(outsider, o.group()).andExpect(status().isNotFound()).andReturn();
        MvcResult missingGroup = getActive(outsider, missing).andExpect(status().isNotFound()).andReturn();

        JSONAssert.assertEquals(NOT_FOUND, body(nonMember), true);
        JSONAssert.assertEquals(NOT_FOUND, body(missingGroup), true);
        assertThat(body(nonMember)).isEqualTo(body(missingGroup));

        addMember(o.group(), outsider, Role.MEMBER, DEFAULT_NOW);
        getActive(outsider, o.group()).andExpect(status().isOk());
    }

    @Test
    void adr005_nonNumericGroupId_400() throws Exception {
        TestUser user = newUser("Mom");
        MvcResult result = mvc.perform(bearer(get("/api/groups/abc/lists/active"), user.token()))
                .andExpect(status().isBadRequest()).andReturn();
        JSONAssert.assertEquals(BAD_REQUEST, body(result), true);
    }
}
