package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.shtaigen.reshima.group.Role;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

/** BR-01 for the add: membership and the group are checked in the locking query itself (ADR-007). */
class ListAccessTest extends ListApiTest {

    void assertNotFound(TestUser user, long groupId, long listId, long... groupsUnchanged) throws Exception {
        List<List<?>> before = new ArrayList<>();
        for (long group : groupsUnchanged) {
            before.add(state(group));
        }

        MvcResult result = addItem(user, groupId, listId, nameJson("Milk")).andExpect(status().isNotFound()).andReturn();

        JSONAssert.assertEquals(NOT_FOUND, body(result), true);
        for (int i = 0; i < groupsUnchanged.length; i++) {
            assertThat(state(groupsUnchanged[i])).isEqualTo(before.get(i));
        }
    }

    @Test
    void br01_nonMember_404_nothingWritten_memberGets201() throws Exception {
        Owner o = owner("Mom");
        TestUser outsider = newUser("Outsider");

        assertNotFound(outsider, o.group(), o.list(), o.group());

        addMember(o.group(), outsider, Role.MEMBER, DEFAULT_NOW);
        addItem(outsider, o.group(), o.list(), nameJson("Milk")).andExpect(status().isCreated());
    }

    @Test
    void br01_missingListId_404_existingList201() throws Exception {
        Owner o = owner("Mom");

        assertNotFound(o.user(), o.group(), o.list() + 1_000_000, o.group());

        addItem(o, nameJson("Milk")).andExpect(status().isCreated());
    }

    @Test
    void br01_missingGroupId_404() throws Exception {
        Owner o = owner("Mom");

        assertNotFound(o.user(), o.group() + 1_000_000, o.list(), o.group());
    }

    /** A list of another group while the caller is a member of both: 404, no item in either list. */
    @Test
    void br01_listOfAnotherGroup_memberOfBoth_404_noItemInEither() throws Exception {
        Owner a = owner("Mom");
        long groupB = createGroup(a.user(), "Work");
        long listB = activeListId(groupB);

        assertNotFound(a.user(), a.group(), listB, a.group(), groupB);
        assertThat(itemCount(a.list())).isZero();
        assertThat(itemCount(listB)).isZero();

        addItem(a.user(), groupB, listB, nameJson("Milk")).andExpect(status().isCreated());
        assertThat(itemCount(listB)).isEqualTo(1);
        assertThat(itemCount(a.list())).isZero();
    }

    @Test
    void adr005_nonNumericIds_400() throws Exception {
        Owner o = owner("Mom");
        for (String path : List.of("/api/groups/x/lists/" + o.list() + "/items", "/api/groups/" + o.group() + "/lists/x/items")) {
            MvcResult result = mvc.perform(bearer(post(path), o.user().token())
                            .contentType(MediaType.APPLICATION_JSON).content(nameJson("Milk")))
                    .andExpect(status().isBadRequest()).andReturn();
            JSONAssert.assertEquals(BAD_REQUEST, body(result), true);
        }
        assertThat(itemCount(o.list())).isZero();
    }
}
