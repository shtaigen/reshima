package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.test.web.servlet.MvcResult;

/** FR-16 delete (IT-04, ADR-007 edit and delete, ADR-008): 204 without a body, the row deleted, {@code revision + 1}. */
class DeleteItemTest extends ListApiTest {

    @Test
    void fr16_deleteByAuthor_204_noBody_rowGone_revisionPlusOne_othersUnchanged() throws Exception {
        Owner o = owner("Mom");
        long milk = addedItem(o, "milk");
        long bread = addedItem(o, "bread");
        Map<String, Object> breadRow = itemRow(bread);
        String breadXmin = xmin("items", bread);
        long revision = revision(o.list());

        MvcResult result = deleteItem(o, milk).andExpect(status().isNoContent()).andReturn();

        assertThat(result.getResponse().getContentAsByteArray()).isEmpty();
        assertThat(result.getResponse().getContentType()).isNull();
        assertThat(count("select count(*) from items where id = ?", milk)).isZero();
        assertThat(revision(o.list())).isEqualTo(revision + 1);
        assertThat(itemRow(bread)).isEqualTo(breadRow);
        assertThat(xmin("items", bread)).isEqualTo(breadXmin);
        assertThat(itemCount(o.list())).isEqualTo(1);
    }

    /** IT-04: a BOUGHT item can be deleted. */
    @Test
    void it04_deleteBoughtItem_204() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");
        markBoughtInSql(item, o.user(), DEFAULT_NOW.plusSeconds(60));
        long revision = revision(o.list());

        deleteItem(o, item).andExpect(status().isNoContent());

        assertThat(count("select count(*) from items where id = ?", item)).isZero();
        assertThat(revision(o.list())).isEqualTo(revision + 1);
    }

    /** A repeated delete → 404 (the item no longer exists); nothing written. */
    @Test
    void adr007_repeatedDelete_404_revisionUnchanged() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");
        deleteItem(o, item).andExpect(status().isNoContent());
        long revision = revision(o.list());
        String listXmin = xmin("week_lists", o.list());
        List<?> before = state(o.group());

        MvcResult result = deleteItem(o, item).andExpect(status().isNotFound()).andReturn();

        JSONAssert.assertEquals(NOT_FOUND, body(result), true);
        assertThat(revision(o.list())).isEqualTo(revision);
        assertThat(xmin("week_lists", o.list())).isEqualTo(listXmin);
        assertThat(state(o.group())).isEqualTo(before);
    }

    /** A deleted item is no longer in the active list; an edit of it → 404. */
    @Test
    void fr16_deletedItem_notInTheActiveList_editIs404() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");

        deleteItem(o, item).andExpect(status().isNoContent());

        String list = body(getActive(o.user(), o.group()).andExpect(status().isOk()).andReturn());
        JSONAssert.assertEquals("{\"items\":[]}", list, false);
        MvcResult edit = edit(o, item, sameValuesJson("milk", 0)).andExpect(status().isNotFound()).andReturn();
        JSONAssert.assertEquals(NOT_FOUND, body(edit), true);
    }

    /** A delete with a body: the body is ignored. */
    @Test
    void fr16_deleteWithABody_bodyIgnored_204() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");

        mvc.perform(deleteRequest(o.user(), o.group(), o.list(), item)
                        .contentType("application/json").content("{\"version\":99}"))
                .andExpect(status().isNoContent());

        assertThat(count("select count(*) from items where id = ?", item)).isZero();
    }
}
