package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.shtaigen.reshima.group.Role;
import java.util.ArrayList;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Who may edit and delete (BR-07, BR-01; ADR-007 edit and delete): the item's author or an ADMIN, else 403;
 * a non-member, another list's or another group's item → 404. And the order of errors: 400 → 404 → 403 → 409
 * {@code LIST_ARCHIVED} → 409 {@code STALE_VERSION}. Every refusal runs both operations and proves that nothing
 * was written; then the same request by someone allowed passes.
 */
class ItemEditAccessTest extends ListApiTest {

    static final String EDIT = editJson("Oat milk", "L", "DAIRY_EGGS", "2%", 0);

    /** Mom (ADMIN, creator), Kid (MEMBER, the author of "milk"), Dad (MEMBER, not the author). */
    record Family(Owner mom, TestUser kid, TestUser dad, long item) {
    }

    Family family() throws Exception {
        Owner mom = owner("Mom");
        TestUser kid = newUser("Kid");
        TestUser dad = newUser("Dad");
        addMember(mom.group(), kid, Role.MEMBER, DEFAULT_NOW);
        addMember(mom.group(), dad, Role.MEMBER, DEFAULT_NOW);
        long item = addedItemBy(kid, mom.group(), mom.list(), "milk");
        return new Family(mom, kid, dad, item);
    }

    /** Edit and delete by {@code user} → {@code status} with {@code expected}; the groups and both xmins unchanged. */
    void assertRefused(TestUser user, long groupId, long listId, long itemId, int status, String expected,
                       long... groupsUnchanged) throws Exception {
        List<List<?>> before = new ArrayList<>();
        for (long group : groupsUnchanged) {
            before.add(state(group));
        }
        boolean itemExists = count("select count(*) from items where id = ?", itemId) == 1;
        String itemXmin = itemExists ? xmin("items", itemId) : null;
        String listXmin = xmin("week_lists", listId);

        MvcResult edit = edit(user, groupId, listId, itemId, EDIT).andReturn();
        String afterEditXmin = itemExists ? xmin("items", itemId) : null;
        MvcResult delete = deleteItem(user, groupId, listId, itemId).andReturn();

        // Soft: a broken check shows the wrong status and the written rows in one report.
        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(edit.getResponse().getStatus()).as("edit status").isEqualTo(status);
        soft.assertThat(afterEditXmin).as("item xmin after the edit").isEqualTo(itemXmin);
        soft.assertThat(delete.getResponse().getStatus()).as("delete status").isEqualTo(status);
        soft.assertThat(count("select count(*) from items where id = ?", itemId) == 1).as("item row exists")
                .isEqualTo(itemExists);
        for (int i = 0; i < groupsUnchanged.length; i++) {
            soft.assertThat(state(groupsUnchanged[i])).as("state of group " + groupsUnchanged[i]).isEqualTo(before.get(i));
        }
        soft.assertThat(xmin("week_lists", listId)).as("list xmin").isEqualTo(listXmin);
        soft.assertAll();
        JSONAssert.assertEquals(expected, body(edit), true);
        JSONAssert.assertEquals(expected, body(delete), true);
    }

    /** The edit by {@code user} → 200, then the delete → 204 and the row is gone. */
    void assertBothPass(TestUser user, long groupId, long listId, long itemId) throws Exception {
        edit(user, groupId, listId, itemId, editJson("Oat milk", "L", "DAIRY_EGGS", "2%", version(itemId)))
                .andExpect(status().isOk());
        deleteItem(user, groupId, listId, itemId).andExpect(status().isNoContent());
        assertThat(count("select count(*) from items where id = ?", itemId)).isZero();
    }

    // --- BR-07 ---

    @Test
    void br07_memberNotAuthor_403_nothingWritten_authorPasses() throws Exception {
        Family f = family();
        Owner o = f.mom();

        assertRefused(f.dad(), o.group(), o.list(), f.item(), 403, FORBIDDEN, o.group());

        assertBothPass(f.kid(), o.group(), o.list(), f.item());
    }

    @Test
    void br07_memberNotAuthor_403_adminNotAuthorPasses() throws Exception {
        Family f = family();
        Owner o = f.mom();

        assertRefused(f.dad(), o.group(), o.list(), f.item(), 403, FORBIDDEN, o.group());

        assertBothPass(o.user(), o.group(), o.list(), f.item());
    }

    /** A MEMBER author passes; an ADMIN author passes (Mom's own item). */
    @Test
    void br07_memberAuthor_andAdminAuthor_pass() throws Exception {
        Family f = family();
        Owner o = f.mom();
        long momsItem = addedItem(o, "bread");

        assertBothPass(f.kid(), o.group(), o.list(), f.item());
        assertBothPass(o.user(), o.group(), o.list(), momsItem);
    }

    /** FR-03: the author was deleted ({@code added_by} null): a MEMBER → 403, an ADMIN passes. */
    @Test
    void br07_authorDeleted_member403_adminPasses() throws Exception {
        Family f = family();
        Owner o = f.mom();
        long orphan = insertItem(o.list(), "coffee", ItemStatus.NEEDED, Category.DRINKS, DEFAULT_NOW);
        assertThat(itemRow(orphan).get("added_by")).isNull();

        assertRefused(f.kid(), o.group(), o.list(), orphan, 403, FORBIDDEN, o.group());

        assertBothPass(o.user(), o.group(), o.list(), orphan);
    }

    /** A promoted MEMBER (now ADMIN) passes for another's item: the role is read, not cached. */
    @Test
    void br07_memberPromotedToAdmin_passes() throws Exception {
        Family f = family();
        Owner o = f.mom();
        assertRefused(f.dad(), o.group(), o.list(), f.item(), 403, FORBIDDEN, o.group());

        jdbc.update("update memberships set role = 'ADMIN' where group_id = ? and user_id = ?", o.group(), f.dad().id());

        assertBothPass(f.dad(), o.group(), o.list(), f.item());
    }

    // --- BR-01 ---

    @Test
    void br01_nonMember_404_thenAsMemberAuthorPasses() throws Exception {
        Owner o = owner("Mom");
        TestUser outsider = newUser("Outsider");
        long item = insertItem(o.list(), "milk", "milk", ItemStatus.NEEDED, Category.OTHER, DEFAULT_NOW,
                outsider.id(), "Outsider");

        assertRefused(outsider, o.group(), o.list(), item, 404, NOT_FOUND, o.group());

        addMember(o.group(), outsider, Role.MEMBER, DEFAULT_NOW);
        assertBothPass(outsider, o.group(), o.list(), item);
    }

    @Test
    void br01_missingItemId_404() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");

        assertRefused(o.user(), o.group(), o.list(), item + 1_000_000, 404, NOT_FOUND, o.group());

        assertBothPass(o.user(), o.group(), o.list(), item);
    }

    @Test
    void adr005_nonNumericIds_400() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");
        List<?> before = state(o.group());
        String base = "/api/groups/" + o.group() + "/lists/" + o.list() + "/items/";
        for (String path : List.of(base + "x", "/api/groups/x/lists/" + o.list() + "/items/" + item,
                "/api/groups/" + o.group() + "/lists/x/items/" + item)) {
            MvcResult edit = mvc.perform(bearer(put(path), o.user().token())
                    .contentType(MediaType.APPLICATION_JSON).content(EDIT)).andExpect(status().isBadRequest()).andReturn();
            MvcResult delete = mvc.perform(bearer(delete(path), o.user().token()))
                    .andExpect(status().isBadRequest()).andReturn();
            JSONAssert.assertEquals(BAD_REQUEST, body(edit), true);
            JSONAssert.assertEquals(BAD_REQUEST, body(delete), true);
        }
        assertThat(state(o.group())).isEqualTo(before);
    }

    /** An item of the group's ARCHIVED list addressed through the ACTIVE list → 404 (not 409, not 403). */
    @Test
    void br01_itemOfAnotherListOfTheGroup_throughTheActiveList_404() throws Exception {
        Owner o = owner("Mom");
        long old = addedItem(o, "milk");
        long active = archiveAndStartNew(o.group(), o.list(), DEFAULT_NOW.plusSeconds(60));

        assertRefused(o.user(), o.group(), active, old, 404, NOT_FOUND, o.group());

        long current = addedItemBy(o.user(), o.group(), active, "bread");
        assertBothPass(o.user(), o.group(), active, current);
    }

    /** An item of group B through group A's list, the caller a member (ADMIN) of both → 404; B unchanged. */
    @Test
    void br01_itemOfAnotherGroup_memberOfBoth_404() throws Exception {
        Owner a = owner("Mom");
        long groupB = createGroup(a.user(), "Work");
        long listB = activeListId(groupB);
        long itemB = addedItemBy(a.user(), groupB, listB, "coffee");
        addedItem(a, "milk");

        assertRefused(a.user(), a.group(), a.list(), itemB, 404, NOT_FOUND, a.group(), groupB);

        assertBothPass(a.user(), groupB, listB, itemB);
    }

    /** A list of group B through group A's path, the caller a member of both → 404. */
    @Test
    void br01_listOfAnotherGroup_memberOfBoth_404() throws Exception {
        Owner a = owner("Mom");
        long groupB = createGroup(a.user(), "Work");
        long listB = activeListId(groupB);
        long itemB = addedItemBy(a.user(), groupB, listB, "coffee");

        assertRefused(a.user(), a.group(), listB, itemB, 404, NOT_FOUND, a.group(), groupB);

        assertBothPass(a.user(), groupB, listB, itemB);
    }

    // --- order of errors (ADR-007) ---

    /** A missing item in an ARCHIVED list: 404 before 403 and 409, also for a MEMBER non-author. */
    @Test
    void adr007_order_missingItemInArchivedList_404() throws Exception {
        Family f = family();
        Owner o = f.mom();
        archiveAndStartNew(o.group(), o.list(), DEFAULT_NOW.plusSeconds(60));

        assertRefused(f.dad(), o.group(), o.list(), f.item() + 1_000_000, 404, NOT_FOUND, o.group());
    }

    /** A MEMBER non-author on an ARCHIVED list: 403 before 409; the author there → 409. */
    @Test
    void adr007_order_memberNotAuthorOnArchivedList_403_authorGets409() throws Exception {
        Family f = family();
        Owner o = f.mom();
        archiveAndStartNew(o.group(), o.list(), DEFAULT_NOW.plusSeconds(60));

        assertRefused(f.dad(), o.group(), o.list(), f.item(), 403, FORBIDDEN, o.group());
        assertRefused(f.kid(), o.group(), o.list(), f.item(), 409, LIST_ARCHIVED, o.group());
    }

    /**
     * The author on an ARCHIVED list with a stale version → 409 {@code LIST_ARCHIVED} (before
     * {@code STALE_VERSION}); the delete → 409 too; nothing written. The list ACTIVE again → both pass.
     */
    @Test
    void adr007_order_authorOnArchivedListWithStaleVersion_listArchived_thenActivePasses() throws Exception {
        Family f = family();
        Owner o = f.mom();
        jdbc.update("update week_lists set status = 'ARCHIVED', closed_at = ? where id = ?",
                java.sql.Timestamp.from(DEFAULT_NOW.plusSeconds(60)), o.list());
        List<?> before = state(o.group());
        String itemXmin = xmin("items", f.item());
        String listXmin = xmin("week_lists", o.list());

        MvcResult stale = edit(f.kid(), o.group(), o.list(), f.item(), editJson("Oat milk", "L", "DRINKS", null, 7))
                .andExpect(status().isConflict()).andReturn();
        MvcResult delete = deleteItem(f.kid(), o.group(), o.list(), f.item())
                .andExpect(status().isConflict()).andReturn();
        MvcResult adminDelete = deleteItem(o.user(), o.group(), o.list(), f.item())
                .andExpect(status().isConflict()).andReturn();

        JSONAssert.assertEquals(LIST_ARCHIVED, body(stale), true);
        JSONAssert.assertEquals(LIST_ARCHIVED, body(delete), true);
        JSONAssert.assertEquals(LIST_ARCHIVED, body(adminDelete), true);
        assertThat(state(o.group())).isEqualTo(before);
        assertThat(xmin("items", f.item())).isEqualTo(itemXmin);
        assertThat(xmin("week_lists", o.list())).isEqualTo(listXmin);

        jdbc.update("update week_lists set status = 'ACTIVE', closed_at = null where id = ?", o.list());
        MvcResult staleActive = edit(f.kid(), o.group(), o.list(), f.item(), editJson("Oat milk", "L", "DRINKS", null, 7))
                .andExpect(status().isConflict()).andReturn();
        JSONAssert.assertEquals(STALE_VERSION, body(staleActive), true);
        assertBothPass(f.kid(), o.group(), o.list(), f.item());
    }

    /** An invalid body and a non-member: 400 (field checks before any query). */
    @Test
    void adr007_order_invalidBodyAndNonMember_400() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");
        TestUser outsider = newUser("Outsider");
        List<?> before = state(o.group());

        MvcResult result = edit(outsider, o.group(), o.list(), item, editJson("", "PCS", "OTHER", null, 0))
                .andExpect(status().isBadRequest()).andReturn();

        JSONAssert.assertEquals(invalid("name", "must not be blank"), body(result), true);
        assertThat(state(o.group())).isEqualTo(before);
    }
}
