package io.github.shtaigen.reshima.group;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.json.JsonCompareMode;

/** {@code GET /api/groups}: FR-05, BR-01, NFR-05 (ADR-007). */
class ListGroupsTest extends GroupApiTest {

    @Test
    void fr05_onlyTheCallersGroups_withTheCallersRole_orderedByNameThenId() throws Exception {
        TestUser alice = newUser("Alice");
        TestUser bob = newUser("Bob");
        long beta = createGroup(alice, "Beta");
        long same1 = createGroup(alice, "Same");
        long alpha = createGroup(alice, "Alpha");
        long same2 = createGroup(alice, "Same");
        long gamma = createGroup(bob, "Gamma");
        addMember(gamma, alice, Role.MEMBER, DEFAULT_NOW);
        createGroup(bob, "Other");   // Bob's only: Alice must not see it

        String expected = """
                [{"id":%d,"name":"Alpha","role":"ADMIN",%s},
                 {"id":%d,"name":"Beta","role":"ADMIN",%s},
                 {"id":%d,"name":"Gamma","role":"MEMBER",%s},
                 {"id":%d,"name":"Same","role":"ADMIN",%s},
                 {"id":%d,"name":"Same","role":"ADMIN",%s}]""".formatted(alpha, DEFAULT_SCHEDULE_JSON,
                beta, DEFAULT_SCHEDULE_JSON, gamma, DEFAULT_SCHEDULE_JSON, same1, DEFAULT_SCHEDULE_JSON,
                same2, DEFAULT_SCHEDULE_JSON);
        mvc.perform(bearer(get("/api/groups"), alice.token()))
                .andExpect(status().isOk())
                .andExpect(content().json(expected, JsonCompareMode.STRICT));
    }

    @Test
    void fr05_noGroups_emptyList() throws Exception {
        mvc.perform(bearer(get("/api/groups"), newUser("Nobody").token()))
                .andExpect(status().isOk())
                .andExpect(content().json("[]", JsonCompareMode.STRICT));
    }
}
