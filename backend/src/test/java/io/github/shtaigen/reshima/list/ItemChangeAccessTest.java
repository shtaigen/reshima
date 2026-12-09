package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.shtaigen.reshima.group.Role;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

/**
 * BR-01 for the delta and the status: membership in the locking query, the item only among the locked list's
 * items (ADR-007). And the order of errors of ADR-007: 400 field checks → 404 list → 404 item → 409
 * {@code LIST_ARCHIVED} → 400 result check / same status.
 */
class ItemChangeAccessTest extends ListApiTest {

    static final String DELTA = deltaJson("1");
    static final String BOUGHT = statusJson("BOUGHT");

    /** Both operations by {@code user} on the path give the 404 body; the named groups are unchanged. */
    void assertNotFound(TestUser user, long groupId, long listId, long itemId, long... groupsUnchanged)
            throws Exception {
        List<List<?>> before = new ArrayList<>();
        for (long group : groupsUnchanged) {
            before.add(state(group));
        }

        MvcResult delta = changeQuantity(user, groupId, listId, itemId, DELTA)
                .andExpect(status().isNotFound()).andReturn();
        MvcResult bought = setStatus(user, groupId, listId, itemId, BOUGHT)
                .andExpect(status().isNotFound()).andReturn();

        JSONAssert.assertEquals(NOT_FOUND, body(delta), true);
        JSONAssert.assertEquals(NOT_FOUND, body(bought), true);
        for (int i = 0; i < groupsUnchanged.length; i++) {
            assertThat(state(groupsUnchanged[i])).isEqualTo(before.get(i));
        }
    }

    void assertBothOk(TestUser user, long groupId, long listId, long itemId) throws Exception {
        changeQuantity(user, groupId, listId, itemId, DELTA).andExpect(status().isOk());
        setStatus(user, groupId, listId, itemId, BOUGHT).andExpect(status().isOk());
    }

    @Test
    void br01_nonMember_404_nothingWritten_memberGets200() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");
        TestUser outsider = newUser("Outsider");

        assertNotFound(outsider, o.group(), o.list(), item, o.group());

        addMember(o.group(), outsider, Role.MEMBER, DEFAULT_NOW);
        assertBothOk(outsider, o.group(), o.list(), item);
    }

    @Test
    void br01_missingItemId_404_existingItem200() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");

        assertNotFound(o.user(), o.group(), o.list(), item + 1_000_000, o.group());

        assertBothOk(o.user(), o.group(), o.list(), item);
    }

    @Test
    void adr005_nonNumericIds_400() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");
        List<?> before = state(o.group());
        String base = "/api/groups/" + o.group() + "/lists/" + o.list() + "/items/";
        for (String path : List.of(base + "x", "/api/groups/x/lists/" + o.list() + "/items/" + item,
                "/api/groups/" + o.group() + "/lists/x/items/" + item)) {
            MvcResult delta = mvc.perform(bearer(post(path + "/quantity"), o.user().token())
                    .contentType(MediaType.APPLICATION_JSON).content(DELTA)).andExpect(status().isBadRequest()).andReturn();
            MvcResult bought = mvc.perform(bearer(put(path + "/status"), o.user().token())
                    .contentType(MediaType.APPLICATION_JSON).content(BOUGHT)).andExpect(status().isBadRequest()).andReturn();
            JSONAssert.assertEquals(BAD_REQUEST, body(delta), true);
            JSONAssert.assertEquals(BAD_REQUEST, body(bought), true);
        }
        assertThat(state(o.group())).isEqualTo(before);
    }

    /**
     * An item of the group's ARCHIVED list addressed through the ACTIVE list: 404, not 409 and not a change of
     * the archived item; both lists and the item unchanged. An item of the active list → 200.
     */
    @Test
    void br01_itemOfAnotherListOfTheGroup_throughTheActiveList_404() throws Exception {
        Owner o = owner("Mom");
        long old = addedItem(o, "milk");
        long active = archiveAndStartNew(o.group(), o.list(), DEFAULT_NOW.plusSeconds(60));

        assertNotFound(o.user(), o.group(), active, old, o.group());

        long current = insertItem(active, "bread", ItemStatus.NEEDED, Category.BAKERY, DEFAULT_NOW);
        assertBothOk(o.user(), o.group(), active, current);
    }

    /** An item of group B through group A's list, the caller a member of both: 404; B's item unchanged. */
    @Test
    void br01_itemOfAnotherGroup_memberOfBoth_404() throws Exception {
        Owner a = owner("Mom");
        long groupB = createGroup(a.user(), "Work");
        long listB = activeListId(groupB);
        long itemB = insertItem(listB, "coffee", ItemStatus.NEEDED, Category.DRINKS, DEFAULT_NOW);
        addedItem(a, "milk");

        assertNotFound(a.user(), a.group(), a.list(), itemB, a.group(), groupB);

        assertBothOk(a.user(), groupB, listB, itemB);
    }

    /** A list of group B through group A's path, the caller a member of both: 404. */
    @Test
    void br01_listOfAnotherGroup_memberOfBoth_404() throws Exception {
        Owner a = owner("Mom");
        long groupB = createGroup(a.user(), "Work");
        long listB = activeListId(groupB);
        long itemB = insertItem(listB, "coffee", ItemStatus.NEEDED, Category.DRINKS, DEFAULT_NOW);

        assertNotFound(a.user(), a.group(), listB, itemB, a.group(), groupB);

        assertBothOk(a.user(), groupB, listB, itemB);
    }

    // --- order of errors (ADR-007) ---

    /** A missing item in an ARCHIVED list: 404 before 409; an existing item there → 409. */
    @Test
    void adr007_order_missingItemInArchivedList_404_existingItem409() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");
        archiveAndStartNew(o.group(), o.list(), DEFAULT_NOW.plusSeconds(60));

        assertNotFound(o.user(), o.group(), o.list(), item + 1_000_000, o.group());

        MvcResult result = changeQuantity(o, item, DELTA).andExpect(status().isConflict()).andReturn();
        JSONAssert.assertEquals(LIST_ARCHIVED, body(result), true);
    }

    /**
     * ARCHIVED and a delta that would break the range: 409 (LIST_ARCHIVED before the result check). The same
     * delta on an active list's item → the result error alone (400); a valid delta → 200.
     */
    @Test
    void adr007_order_archivedAndOutOfRangeResult_409_thenResultError_then200() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");
        long active = archiveAndStartNew(o.group(), o.list(), DEFAULT_NOW.plusSeconds(60));
        List<?> before = state(o.group());

        MvcResult archived = changeQuantity(o, item, deltaJson("-5")).andExpect(status().isConflict()).andReturn();
        JSONAssert.assertEquals(LIST_ARCHIVED, body(archived), true);
        assertThat(state(o.group())).isEqualTo(before);

        long current = insertItem(active, "milk", ItemStatus.NEEDED, Category.DAIRY_EGGS, DEFAULT_NOW);
        MvcResult range = changeQuantity(o.user(), o.group(), active, current, deltaJson("-5"))
                .andExpect(status().isBadRequest()).andReturn();
        JSONAssert.assertEquals(invalid("delta", "must not make the quantity 0 or less"), body(range), true);
        changeQuantity(o.user(), o.group(), active, current, deltaJson("-0.5")).andExpect(status().isOk());
    }

    /** ARCHIVED and the same status: 409 (BR-12), not 200; on an active list the same status → 200. */
    @Test
    void adr007_order_archivedAndSameStatus_409_activeSameStatus200() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");
        long active = archiveAndStartNew(o.group(), o.list(), DEFAULT_NOW.plusSeconds(60));
        List<?> before = state(o.group());

        MvcResult archived = setStatus(o, item, statusJson("NEEDED")).andExpect(status().isConflict()).andReturn();
        JSONAssert.assertEquals(LIST_ARCHIVED, body(archived), true);
        assertThat(state(o.group())).isEqualTo(before);

        long current = insertItem(active, "milk", ItemStatus.NEEDED, Category.DAIRY_EGGS, DEFAULT_NOW);
        setStatus(o.user(), o.group(), active, current, statusJson("NEEDED")).andExpect(status().isOk());
    }
}
