package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** NFR-02: item names and notes are never logged; 409 and handled 400 are not logged (ADR-005). */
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
}
