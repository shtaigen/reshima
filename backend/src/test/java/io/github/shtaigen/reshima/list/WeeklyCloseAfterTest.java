package io.github.shtaigen.reshima.list;

import static io.github.shtaigen.reshima.list.WeeklyCloseJobTest.FIRST_CLOSE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/**
 * After the real weekly close (ADR-011): the old week is read-only (BR-12), the new week takes the same
 * requests (LS-02), and a client polling with the old week's ETag gets the new list (ADR-010).
 */
class WeeklyCloseAfterTest extends ListApiTest {

    private void assertArchived(ResultActions request) throws Exception {
        MvcResult result = request.andExpect(status().isConflict()).andReturn();
        JSONAssert.assertEquals(LIST_ARCHIVED, body(result), true);
    }

    @Test
    void br12_afterClose_add_delta_status_edit_delete_onOldList_409ListArchived() throws Exception {
        Owner o = owner("Mom");
        long milk = addedItem(o, "Milk");
        runCloseAt(FIRST_CLOSE);
        List<?> before = state(o.group());

        assertArchived(addItem(o, nameJson("Bread")));
        assertArchived(changeQuantity(o, milk, deltaJson("1")));
        assertArchived(setStatus(o, milk, statusJson("BOUGHT")));
        assertArchived(edit(o, milk, editJson("Oat milk", "L", "DAIRY_EGGS", null, 0)));
        assertArchived(deleteItem(o, milk));

        assertThat(state(o.group())).isEqualTo(before);
    }

    @Test
    void ls02_afterClose_sameRequestsOnNewList_pass() throws Exception {
        Owner o = owner("Mom");
        addedItem(o, "Milk");
        runCloseAt(FIRST_CLOSE);
        long next = activeListId(o.group());

        long milk = addedItemBy(o.user(), o.group(), next, "Milk"); // 201: no duplicate across weeks
        changeQuantity(o.user(), o.group(), next, milk, deltaJson("1")).andExpect(status().isOk());
        setStatus(o.user(), o.group(), next, milk, statusJson("BOUGHT")).andExpect(status().isOk());
        edit(o.user(), o.group(), next, milk, editJson("Oat milk", "L", "DAIRY_EGGS", null, 0))
                .andExpect(status().isOk());
        deleteItem(o.user(), o.group(), next, milk).andExpect(status().isNoContent());

        assertThat(itemCount(next)).isZero();
        assertThat(revision(next)).isEqualTo(5);
        assertThat(itemCount(o.list())).isEqualTo(1);
    }

    /** {@code ls02_newWeek_*} of {@code ListETagTest}, with the real job: both lists at revision 0. */
    @Test
    void ls02_newWeek_realJob_sameRevision0_oldEtag_200_newListIdInBodyAndEtag() throws Exception {
        Owner o = owner("Mom");
        String old = view(o, null).getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(old).isEqualTo(weak(o.list(), 0));

        runCloseAt(FIRST_CLOSE);
        long next = activeListId(o.group());

        assertNewList(view(o, old), next, 0);
    }

    /** The same with revision 1 on both lists (each raised by an add through the API). */
    @Test
    void ls02_newWeek_realJob_sameNonZeroRevision_oldEtag_200_newListIdInBodyAndEtag() throws Exception {
        Owner o = owner("Mom");
        addedItem(o, "Milk");
        String old = view(o, null).getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(old).isEqualTo(weak(o.list(), 1));

        runCloseAt(FIRST_CLOSE);
        long next = activeListId(o.group());
        addedItemBy(o.user(), o.group(), next, "Bread");

        assertNewList(view(o, old), next, 1);
    }

    private MvcResult view(Owner o, String ifNoneMatch) throws Exception {
        var request = bearer(get("/api/groups/" + o.group() + "/lists/active"), o.user().token());
        if (ifNoneMatch != null) {
            request.header(HttpHeaders.IF_NONE_MATCH, ifNoneMatch);
        }
        return mvc.perform(request).andReturn();
    }

    private void assertNewList(MvcResult result, long next, long revision) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(result.getResponse().getHeader(HttpHeaders.ETAG)).isEqualTo(weak(next, revision));
        String body = body(result);
        assertThat(((Number) JsonPath.read(body, "$.id")).longValue()).isEqualTo(next);
        assertThat(((Number) JsonPath.read(body, "$.revision")).longValue()).isEqualTo(revision);
    }

    private static String weak(long listId, long revision) {
        return "W/\"" + listId + "-" + revision + "\"";
    }
}
