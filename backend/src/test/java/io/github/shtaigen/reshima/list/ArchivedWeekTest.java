package io.github.shtaigen.reshima.list;

import static io.github.shtaigen.reshima.list.WeeklyCloseJobTest.FIRST_CLOSE;
import static io.github.shtaigen.reshima.list.WeeklyCloseJobTest.SECOND_CLOSE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.jayway.jsonpath.JsonPath;
import io.github.shtaigen.reshima.group.Role;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MvcResult;

/**
 * {@code GET /api/groups/{groupId}/lists/{listId}} (ADR-007 History API; FR-18, BR-01, BR-08, BR-12, NFR-05):
 * one archived week with all its items. Every 404 is paired with the request that differs only by its cause.
 */
class ArchivedWeekTest extends HistoryApiTest {

    void assertWeek(MvcResult result, String expectedJson) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JSONAssert.assertEquals(expectedJson, body(result), true);
    }

    void assertNotFound(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(404);
        JSONAssert.assertEquals(NOT_FOUND, body(result), true);
        assertThat(ListETagTest.headers(result)).isEqualTo(ListETagTest.problemHeaders());
    }

    @Test
    void fr18_exactFields_closedAtNotNull_noRevision() throws Exception {
        Owner o = owner("Mom");
        long milk = addedItem(o, "Milk");
        closeAt(o.group(), FIRST_CLOSE);

        MvcResult result = getWeek(o.user(), o.group(), o.list());

        assertWeek(result, weekJson(o.list(), milk));
        Map<String, Object> week = JsonPath.read(body(result), "$");
        assertThat(week).containsOnlyKeys("id", "startedAt", "closesAt", "closedAt", "items");
        assertThat(week.get("closedAt")).isEqualTo(FIRST_CLOSE.toString());
    }

    /**
     * NFR-05 across categories: category order, then NEEDED before BOUGHT, then {@code created_at}, then id. Yogurt
     * is added before Milk (lower id) but with a later {@code created_at}; Butter and Cream share one
     * {@code created_at}. BOUGHT items carry {@code boughtById}, {@code boughtByName}, {@code boughtAt}.
     */
    @Test
    void nfr05_itemsOrdered_categoryThenNeededBeforeBoughtThenCreatedAtThenId() throws Exception {
        Owner o = owner("Mom");
        long batteries = addedItemIn(o.user(), o.group(), o.list(), "Batteries", Category.OTHER);
        CLOCK.set(DEFAULT_NOW.plus(Duration.ofHours(2)));
        long yogurt = addedItemIn(o.user(), o.group(), o.list(), "Yogurt", Category.DAIRY_EGGS);
        CLOCK.set(DEFAULT_NOW.plus(Duration.ofMinutes(30)));
        long milk = addedItemIn(o.user(), o.group(), o.list(), "Milk", Category.DAIRY_EGGS);
        CLOCK.set(DEFAULT_NOW.plus(Duration.ofHours(3)));
        long butter = addedItemIn(o.user(), o.group(), o.list(), "Butter", Category.DAIRY_EGGS);
        long cream = addedItemIn(o.user(), o.group(), o.list(), "Cream", Category.DAIRY_EGGS);
        CLOCK.set(DEFAULT_NOW.plus(Duration.ofMinutes(10)));
        long cheese = addedItemIn(o.user(), o.group(), o.list(), "Cheese", Category.DAIRY_EGGS);
        long bread = addedItemIn(o.user(), o.group(), o.list(), "Bread", Category.BAKERY);
        long apples = addedItemIn(o.user(), o.group(), o.list(), "Apples", Category.PRODUCE);
        CLOCK.set(DEFAULT_NOW.plus(Duration.ofHours(4)));
        markBought(o.user(), o.group(), o.list(), cheese);
        markBought(o.user(), o.group(), o.list(), bread);
        closeAt(o.group(), FIRST_CLOSE);

        MvcResult result = getWeek(o.user(), o.group(), o.list());

        assertWeek(result, weekJson(o.list(), apples, milk, yogurt, butter, cream, cheese, bread, batteries));
        Map<String, Object> boughtCheese = JsonPath.read(body(result), "$.items[5]");
        assertThat(boughtCheese).containsEntry("status", "BOUGHT").containsEntry("boughtById", (int) o.user().id())
                .containsEntry("boughtByName", "Mom")
                .containsEntry("boughtAt", DEFAULT_NOW.plus(Duration.ofHours(4)).toString());
    }

    /** BR-08: the author deleted after the close (by hand, ADR-014) → ids null, the stored names kept. */
    @Test
    void br08_authorDeletedAfterClose_addedByIdNull_nameKept() throws Exception {
        Owner o = owner("Mom");
        TestUser helper = newUser("Helper");
        addMember(o.group(), helper, Role.MEMBER, DEFAULT_NOW);
        long milk = addedItemIn(helper, o.group(), o.list(), "Milk", Category.DAIRY_EGGS);
        markBought(helper, o.group(), o.list(), milk);
        closeAt(o.group(), FIRST_CLOSE);

        jdbc.update("delete from users where id = ?", helper.id());

        MvcResult result = getWeek(o.user(), o.group(), o.list());
        assertWeek(result, weekJson(o.list(), milk));
        Map<String, Object> item = JsonPath.read(body(result), "$.items[0]");
        assertThat(item).containsEntry("addedById", null).containsEntry("addedByName", "Helper")
                .containsEntry("boughtById", null).containsEntry("boughtByName", "Helper");
    }

    @Test
    void fr18_emptyArchivedWeek_itemsEmpty() throws Exception {
        Owner o = owner("Mom");
        closeAt(o.group(), FIRST_CLOSE);

        assertWeek(getWeek(o.user(), o.group(), o.list()), weekJson(o.list()));
    }

    @Test
    void br01_activeList_404_archivedWeek200() throws Exception {
        Owner o = owner("Mom");
        long active = closeAt(o.group(), FIRST_CLOSE);

        assertNotFound(getWeek(o.user(), o.group(), active));

        assertWeek(getWeek(o.user(), o.group(), o.list()), weekJson(o.list()));
    }

    @Test
    void br01_missingListId_404_existingWeek200() throws Exception {
        Owner o = owner("Mom");
        closeAt(o.group(), FIRST_CLOSE);

        assertNotFound(getWeek(o.user(), o.group(), o.list() + 1_000_000));

        assertWeek(getWeek(o.user(), o.group(), o.list()), weekJson(o.list()));
    }

    @Test
    void br01_weekOfAnotherGroup_memberOfBoth_404_ownGroup200() throws Exception {
        Owner a = owner("Mom");
        long groupB = createGroup(a.user(), "Work");
        long listB = activeListId(groupB);
        runCloseAt(FIRST_CLOSE);

        assertNotFound(getWeek(a.user(), a.group(), listB));

        assertWeek(getWeek(a.user(), groupB, listB), weekJson(listB));
    }

    @Test
    void br01_nonMember_404_afterJoining200() throws Exception {
        Owner o = owner("Mom");
        long milk = addedItem(o, "Milk");
        closeAt(o.group(), FIRST_CLOSE);
        TestUser outsider = newUser("Outsider");

        assertNotFound(getWeek(outsider, o.group(), o.list()));
        assertNotFound(getWeek(outsider, o.group() + 1_000_000, o.list()));

        addMember(o.group(), outsider, Role.MEMBER, DEFAULT_NOW);
        assertWeek(getWeek(outsider, o.group(), o.list()), weekJson(o.list(), milk));
    }

    @Test
    void adr005_nonNumericGroupIdOrListId_400() throws Exception {
        Owner o = owner("Mom");
        closeAt(o.group(), FIRST_CLOSE);

        for (MvcResult result : List.of(getWeek(o.user(), "abc", o.list()), getWeek(o.user(), o.group(), "x"))) {
            assertThat(result.getResponse().getStatus()).isEqualTo(400);
            JSONAssert.assertEquals(BAD_REQUEST, body(result), true);
        }
        assertWeek(getWeek(o.user(), o.group(), o.list()), weekJson(o.list()));
    }

    @Test
    void adr006_noToken_401() throws Exception {
        Owner o = owner("Mom");
        closeAt(o.group(), FIRST_CLOSE);

        MvcResult result = mvc.perform(get(weekPath(o.group(), o.list()))).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(401);
        JSONAssert.assertEquals(ListETagTest.UNAUTHORIZED, body(result), true);
        assertThat(result.getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo("Bearer");
        assertWeek(getWeek(o.user(), o.group(), o.list()), weekJson(o.list()));
    }

    /** FR-18, ADR-007: the client filters; a query parameter is ignored and every item comes back. */
    @Test
    void adr007_queryParameterIgnored_allItems() throws Exception {
        Owner o = owner("Mom");
        long milk = addedItem(o, "Milk");
        long bread = addedItem(o, "Bread");
        markBought(o.user(), o.group(), o.list(), bread);
        closeAt(o.group(), FIRST_CLOSE);

        MvcResult result = mvc.perform(bearer(get(weekPath(o.group(), o.list())).param("status", "NEEDED"),
                o.user().token())).andReturn();

        assertWeek(result, weekJson(o.list(), milk, bread));
    }

    /** BR-12: a later close changes nothing in an archived week. */
    @Test
    void br12_weekUnchangedAfterLaterClose() throws Exception {
        Owner o = owner("Mom");
        addedItem(o, "Milk");
        long next = closeAt(o.group(), FIRST_CLOSE);
        String before = body(getWeek(o.user(), o.group(), o.list()));
        addedItemBy(o.user(), o.group(), next, "Milk");

        closeAt(o.group(), SECOND_CLOSE);

        MvcResult after = getWeek(o.user(), o.group(), o.list());
        assertThat(after.getResponse().getStatus()).isEqualTo(200);
        assertThat(body(after)).isEqualTo(before);
        assertWeek(getWeek(o.user(), o.group(), next), weekJson(next, itemIdsOf(next)));
    }

    private long[] itemIdsOf(long listId) {
        return jdbc.queryForList("select id from items where list_id = ? order by id", Long.class, listId)
                .stream().mapToLong(Long::longValue).toArray();
    }
}
