package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** NFR-08: the lists and items operations list their 4xx responses as Problem Details. */
class ListApiDocsTest extends ListApiTest {

    @Test
    void nfr08_everyOperationListsIts4xx() throws Exception {
        String docs = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertResponses(docs, "/api/groups/{groupId}/lists/active", "get", "200", "400", "401", "404");
        assertResponses(docs, "/api/groups/{groupId}/lists/{listId}/items", "post", "201", "400", "401", "404", "409");
        assertResponses(docs, "/api/groups/{groupId}/lists/{listId}/items/{itemId}/quantity", "post",
                "200", "400", "401", "404", "409");
        assertResponses(docs, "/api/groups/{groupId}/lists/{listId}/items/{itemId}/status", "put",
                "200", "400", "401", "404", "409");
        assertResponses(docs, "/api/groups/{groupId}/lists/{listId}/items/{itemId}", "put",
                "200", "400", "401", "403", "404", "409");
        assertResponses(docs, "/api/groups/{groupId}/lists/{listId}/items/{itemId}", "delete",
                "204", "400", "401", "403", "404", "409");
    }

    private static void assertResponses(String docs, String path, String method, String... codes) {
        Map<String, Object> responses = JsonPath.read(docs, "$.paths['" + path + "']." + method + ".responses");
        assertThat(responses).as(method + " " + path).containsOnlyKeys(codes);
        for (String code : codes) {
            if (code.startsWith("4")) {
                Map<String, Object> content = JsonPath.read(docs,
                        "$.paths['" + path + "']." + method + ".responses['" + code + "'].content");
                assertThat(content).as(method + " " + path + " " + code).containsKey("application/problem+json");
            }
        }
    }
}
