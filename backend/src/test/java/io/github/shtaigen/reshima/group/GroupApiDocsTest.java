package io.github.shtaigen.reshima.group;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** NFR-08: every groups, members and invites operation lists its 4xx responses as Problem Details. */
class GroupApiDocsTest extends GroupApiTest {

    @Test
    void nfr08_everyOperationListsIts4xx() throws Exception {
        String docs = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertResponses(docs, "/api/groups", "post", "201", "400", "401");
        assertResponses(docs, "/api/groups", "get", "200", "401");
        assertResponses(docs, "/api/groups/{groupId}", "get", "200", "400", "401", "404");
        assertResponses(docs, "/api/groups/{groupId}/members", "get", "200", "400", "401", "404");
        assertResponses(docs, "/api/groups/{groupId}/members/{userId}/role", "put", "200", "400", "401", "403", "404", "409");
        assertResponses(docs, "/api/groups/{groupId}/members/{userId}", "delete", "204", "400", "401", "403", "404", "409");
        assertResponses(docs, "/api/groups/{groupId}/invites", "post", "201", "400", "401", "403", "404");
        assertResponses(docs, "/api/groups/{groupId}/invites", "get", "200", "400", "401", "403", "404");
        assertResponses(docs, "/api/groups/{groupId}/invites/{inviteId}", "delete", "204", "400", "401", "403", "404");
        assertResponses(docs, "/api/invites/join", "post", "200", "400", "401", "404");
        assertThat(docs).doesNotContain("CurrentUser", "currentUser");
    }

    private static void assertResponses(String docs, String path, String method, String... codes) {
        Map<String, Object> responses = JsonPath.read(docs, "$.paths['" + path + "']." + method + ".responses");
        assertThat(responses).as(method + " " + path).containsKeys(codes);
        for (String code : codes) {
            if (code.startsWith("4")) {
                Map<String, Object> content = JsonPath.read(docs,
                        "$.paths['" + path + "']." + method + ".responses['" + code + "'].content");
                assertThat(content).as(method + " " + path + " " + code).containsKey("application/problem+json");
            }
        }
    }
}
