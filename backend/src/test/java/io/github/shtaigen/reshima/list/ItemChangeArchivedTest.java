package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/**
 * BR-12 for the delta and the status: an ARCHIVED list is read-only → 409 {@code LIST_ARCHIVED}, nothing
 * written (the group's rows and the {@code xmin} of the item and the list). With only the cause removed (the
 * list ACTIVE again) the same request gives 200.
 */
class ItemChangeArchivedTest extends ListApiTest {

    interface Change {
        ResultActions run(Owner o, long item) throws Exception;
    }

    void archive(long listId) {
        jdbc.update("update week_lists set status = 'ARCHIVED', closed_at = ? where id = ?",
                Timestamp.from(DEFAULT_NOW.plusSeconds(60)), listId);
    }

    void reopen(long listId) {
        jdbc.update("update week_lists set status = 'ACTIVE', closed_at = null where id = ?", listId);
    }

    void assertArchived(Owner o, long item, Change change) throws Exception {
        archive(o.list());
        List<?> before = state(o.group());
        String itemXmin = xmin("items", item);
        String listXmin = xmin("week_lists", o.list());

        MvcResult result = change.run(o, item).andExpect(status().isConflict()).andReturn();

        JSONAssert.assertEquals(LIST_ARCHIVED, body(result), true);
        assertThat(state(o.group())).isEqualTo(before);
        assertThat(xmin("items", item)).isEqualTo(itemXmin);
        assertThat(xmin("week_lists", o.list())).isEqualTo(listXmin);

        reopen(o.list());
        change.run(o, item).andExpect(status().isOk());
    }

    @Test
    void br12_delta_409ListArchived_nothingWritten() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");

        assertArchived(o, item, (owner, id) -> changeQuantity(owner, id, deltaJson("1")));
    }

    @Test
    void br12_bought_409ListArchived_nothingWritten() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");

        assertArchived(o, item, (owner, id) -> setStatus(owner, id, statusJson("BOUGHT")));
    }

    @Test
    void br12_undo_409ListArchived_nothingWritten() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");
        markBoughtInSql(item, o.user(), DEFAULT_NOW.plusSeconds(10));

        assertArchived(o, item, (owner, id) -> setStatus(owner, id, statusJson("NEEDED")));
    }
}
