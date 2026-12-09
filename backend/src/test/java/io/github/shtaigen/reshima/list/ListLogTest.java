package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * NFR-02: item names, notes, deltas and statuses are never logged; 409 and handled 400 are not logged
 * (ADR-005).
 */
@ExtendWith(OutputCaptureExtension.class)
class ListLogTest extends ListApiTest {

    @Test
    void nfr02_itemNameAndNoteNotLogged_in201_409_and400(CapturedOutput output) throws Exception {
        Owner o = owner("Mom");
        String name = "name-" + UUID.randomUUID();
        String note = "note-" + UUID.randomUUID();
        String longNote = "long-" + UUID.randomUUID() + "x".repeat(200);

        addItem(o, json(Map.of("name", name, "note", note))).andExpect(status().isCreated());
        addItem(o, json(Map.of("name", name))).andExpect(status().isConflict());
        archiveAndStartNew(o.group(), o.list(), DEFAULT_NOW.plusSeconds(60));
        addItem(o, json(Map.of("name", name))).andExpect(status().isConflict());
        addItem(o, json(Map.of("name", name, "note", longNote))).andExpect(status().isBadRequest());
        addItem(o, json(Map.of("name", name, "quantity", note))).andExpect(status().isBadRequest());

        assertThat(output.getAll()).doesNotContain(name).doesNotContain(note).doesNotContain(longNote.substring(0, 41))
                .doesNotContain("DUPLICATE").doesNotContain("LIST_ARCHIVED");
    }

    /**
     * NFR-02 for the delta and the status: the item name, note, deltas and statuses are not in the output of
     * a 200 delta, a 400 delta (field and result check), 200 status changes and 409s; 409 not logged.
     */
    @Test
    void nfr02_deltaAndStatusNotLogged_in200_400_and409(CapturedOutput output) throws Exception {
        Owner o = owner("Mom");
        String name = "name-" + UUID.randomUUID();
        String note = "note-" + UUID.randomUUID();
        long item = ((Number) JsonPath.read(addItem(o, json(Map.of("name", name, "note", note)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id")).longValue();

        changeQuantity(o, item, deltaJson("17.31")).andExpect(status().isOk());
        changeQuantity(o, item, deltaJson("0.137")).andExpect(status().isBadRequest());
        changeQuantity(o, item, deltaJson("-4321.09")).andExpect(status().isBadRequest());
        setStatus(o, item, statusJson("BOUGHT")).andExpect(status().isOk());
        setStatus(o, item, statusJson("NEEDED")).andExpect(status().isOk());
        archiveAndStartNew(o.group(), o.list(), DEFAULT_NOW.plusSeconds(60));
        changeQuantity(o, item, deltaJson("17.31")).andExpect(status().isConflict());
        setStatus(o, item, statusJson("BOUGHT")).andExpect(status().isConflict());

        assertThat(output.getAll()).doesNotContain(name).doesNotContain(note)
                .doesNotContain("17.31").doesNotContain("0.137").doesNotContain("4321.09")
                .doesNotContain("BOUGHT").doesNotContain("NEEDED").doesNotContain("LIST_ARCHIVED");
    }

    /**
     * NFR-02 for the edit and the delete: names, notes and versions are not in the output of a 200 edit, a 400,
     * a 409 {@code STALE_VERSION}, a 403 and a 204 delete. The 403 is logged once, with the fixed INFO line of
     * {@code ApiExceptionHandler} (no ids, no values); 409 not logged (ADR-005).
     */
    @Test
    void nfr02_editAndDeleteNotLogged_in200_400_403_409_204(CapturedOutput output) throws Exception {
        Owner o = owner("Mom");
        TestUser dad = newUser("Dad");
        addMember(o.group(), dad, io.github.shtaigen.reshima.group.Role.MEMBER, DEFAULT_NOW);
        long item = addedItem(o, "milk");
        String name = "name-" + UUID.randomUUID();
        String note = "note-" + UUID.randomUUID();
        String otherName = "other-" + UUID.randomUUID();
        String longNote = "long-" + UUID.randomUUID() + "x".repeat(200);

        edit(o, item, editJson(name, "L", "DRINKS", note, 0)).andExpect(status().isOk());
        edit(o, item, editJson(otherName, "L", "DRINKS", longNote, 1)).andExpect(status().isBadRequest());
        edit(o, item, editJson(otherName, "L", "DRINKS", note, 7654321)).andExpect(status().isConflict());
        edit(dad, o.group(), o.list(), item, editJson(otherName, "L", "DRINKS", note, 1))
                .andExpect(status().isForbidden());
        deleteItem(o, item).andExpect(status().isNoContent());

        assertThat(output.getAll()).doesNotContain(name).doesNotContain(note).doesNotContain(otherName)
                .doesNotContain(longNote.substring(0, 41)).doesNotContain("7654321").doesNotContain("STALE_VERSION");
        assertThat(output.getAll().split("403: group role does not allow the operation", -1)).hasSize(2);
    }
}
