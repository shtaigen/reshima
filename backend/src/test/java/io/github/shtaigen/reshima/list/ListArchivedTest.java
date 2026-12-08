package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.test.web.servlet.MvcResult;

/** BR-12: an ARCHIVED list is read-only; 409 {@code LIST_ARCHIVED} comes before {@code DUPLICATE} (ADR-005). */
class ListArchivedTest extends ListApiTest {

    void assertArchived(Owner o, String bodyJson) throws Exception {
        List<?> before = state(o.group());

        MvcResult result = addItem(o, bodyJson).andExpect(status().isConflict()).andReturn();

        JSONAssert.assertEquals(LIST_ARCHIVED, body(result), true);
        assertThat(state(o.group())).isEqualTo(before);
    }

    @Test
    void br12_addToArchivedList_409ListArchived_nothingWritten_activeList201() throws Exception {
        Owner o = owner("Mom");
        long active = archiveAndStartNew(o.group(), o.list(), DEFAULT_NOW.plusSeconds(60));

        assertArchived(o, nameJson("Bread"));
        assertArchived(o, json(Map.of("name", "Bread", "onDuplicate", "ADD_SEPARATE")));

        addItem(o.user(), o.group(), active, nameJson("Bread")).andExpect(status().isCreated());
        assertThat(revision(o.list())).isZero();
    }

    /** Both apply: LIST_ARCHIVED, not DUPLICATE. */
    @Test
    void br12_archivedListWithADuplicate_listArchivedFirst() throws Exception {
        Owner o = owner("Mom");
        insertItem(o.list(), "Milk", ItemStatus.NEEDED, Category.DAIRY_EGGS, DEFAULT_NOW);
        archiveAndStartNew(o.group(), o.list(), DEFAULT_NOW.plusSeconds(60));

        assertArchived(o, nameJson("milk"));
        assertThat(itemCount(o.list())).isEqualTo(1);
    }
}
