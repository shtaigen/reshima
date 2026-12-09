package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.ResultActions;

/**
 * NFR-02: item names, notes, deltas, statuses and {@code If-None-Match} values are never logged; 409, handled
 * 400 and 304 are not logged (ADR-005, ADR-010).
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

    /**
     * NFR-02 for ADR-010: the {@code If-None-Match} value is not in the output of a 304, a 200 (no match, a
     * malformed value, a valid tag followed by junk) or a 404 of a non-member; a 304 is not logged.
     */
    @Test
    void nfr02_ifNoneMatchValueNotLogged_in304_200_404(CapturedOutput output) throws Exception {
        Owner o = owner("Mom");
        TestUser outsider = newUser("Outsider");
        String tag = "tag-" + UUID.randomUUID();
        String malformed = "malformed-" + UUID.randomUUID();
        String junk = "junk-" + UUID.randomUUID();
        String current = "W/\"" + o.list() + "-0\"";
        int before = output.getAll().length();

        getActiveWith(o.user(), o.group(), current + ", W/\"" + tag + "\"").andExpect(status().isNotModified());
        getActiveWith(o.user(), o.group(), "W/\"" + tag + "\"").andExpect(status().isOk());
        getActiveWith(o.user(), o.group(), malformed).andExpect(status().isOk());
        getActiveWith(o.user(), o.group(), current + ", " + junk).andExpect(status().isOk());
        getActiveWith(outsider, o.group(), "W/\"" + tag + "\"").andExpect(status().isNotFound());

        assertThat(output.getAll()).doesNotContain(tag).doesNotContain(malformed).doesNotContain(junk);
        assertThat(output.getAll().substring(before)).doesNotContainIgnoringCase("not modified");
    }

    private ResultActions getActiveWith(TestUser user, long groupId, String ifNoneMatch) throws Exception {
        return mvc.perform(bearer(get("/api/groups/" + groupId + "/lists/active"), user.token())
                .header(HttpHeaders.IF_NONE_MATCH, ifNoneMatch));
    }
}
