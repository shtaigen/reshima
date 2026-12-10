package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * NFR-08: the lists and items operations list their 4xx responses as Problem Details; the active list documents
 * 304, {@code If-None-Match}, {@code ETag} and {@code Cache-Control} (ADR-010).
 */
class ListApiDocsTest extends ListApiTest {

    @Test
    void nfr08_everyOperationListsIts4xx() throws Exception {
        String docs = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertResponses(docs, "/api/groups/{groupId}/lists/active", "get", "200", "304", "400", "401", "404");
        assertResponses(docs, "/api/groups/{groupId}/lists/archived", "get", "200", "400", "401", "404");
        assertResponses(docs, "/api/groups/{groupId}/lists/{listId}", "get", "200", "400", "401", "404");
        assertResponses(docs, "/api/groups/{groupId}/lists/{listId}/items", "post", "201", "400", "401", "404", "409");
        assertResponses(docs, "/api/groups/{groupId}/lists/{listId}/copy", "post", "200", "400", "401", "404", "409");
        assertResponses(docs, "/api/groups/{groupId}/lists/{listId}/items/{itemId}/quantity", "post",
                "200", "400", "401", "404", "409");
        assertResponses(docs, "/api/groups/{groupId}/lists/{listId}/items/{itemId}/status", "put",
                "200", "400", "401", "404", "409");
        assertResponses(docs, "/api/groups/{groupId}/lists/{listId}/items/{itemId}", "put",
                "200", "400", "401", "403", "404", "409");
        assertResponses(docs, "/api/groups/{groupId}/lists/{listId}/items/{itemId}", "delete",
                "204", "400", "401", "403", "404", "409");
    }

    /**
     * NFR-08 for ADR-010: {@code If-None-Match} is an optional header parameter; 200 and 304 document
     * {@code ETag} and {@code Cache-Control}; 304 has no content; 200 has the list as JSON.
     */
    @Test
    void nfr08_activeList_ifNoneMatchParameter_etagAndCacheControlHeaders_304WithoutContent() throws Exception {
        String docs = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String operation = "$.paths['/api/groups/{groupId}/lists/active'].get";

        List<Map<String, Object>> headerParameters = JsonPath.read(docs,
                operation + ".parameters[?(@.name == 'If-None-Match')]");
        assertThat(headerParameters).hasSize(1);
        assertThat(headerParameters.getFirst()).containsEntry("in", "header");
        assertThat(headerParameters.getFirst().get("required")).isNotEqualTo(true);
        List<String> parameterNames = JsonPath.read(docs, operation + ".parameters[*].name");
        assertThat(parameterNames).containsExactlyInAnyOrder("groupId", "If-None-Match");

        for (String code : List.of("200", "304")) {
            Map<String, Object> headers = JsonPath.read(docs, operation + ".responses['" + code + "'].headers");
            assertThat(headers).as(code).containsOnlyKeys("ETag", "Cache-Control");
        }
        Map<String, Object> notModified = JsonPath.read(docs, operation + ".responses['304']");
        assertThat(notModified).doesNotContainKey("content");
        Map<String, Object> okContent = JsonPath.read(docs, operation + ".responses['200'].content");
        assertThat(okContent).containsOnlyKeys("application/json");
        String okSchema = JsonPath.read(docs, operation + ".responses['200'].content['application/json'].schema.$ref");
        assertThat(okSchema).endsWith("/ActiveListResponse");
    }

    /**
     * NFR-08 for ADR-007 History API: the weeks are an array of summaries; one week is its own schema. The 200 is
     * derived by springdoc from the return type and {@code @ResponseStatus}, so its media type is springdoc's
     * default {@code *}{@code /*}, as for the other {@code @ResponseStatus} operations.
     */
    @Test
    void nfr08_history_200Schemas() throws Exception {
        String docs = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String weeks = "$.paths['/api/groups/{groupId}/lists/archived'].get.responses['200'].content['*/*'].schema";
        String week = "$.paths['/api/groups/{groupId}/lists/{listId}'].get.responses['200'].content['*/*'].schema";

        assertThat((String) JsonPath.read(docs, weeks + ".type")).isEqualTo("array");
        assertThat((String) JsonPath.read(docs, weeks + ".items.$ref")).endsWith("/ArchivedListSummary");
        assertThat((String) JsonPath.read(docs, week + ".$ref")).endsWith("/ArchivedListResponse");
    }

    /** NFR-08 for ADR-007 Copy API: the 200 is {@code {created, increased}} (springdoc's default media type). */
    @Test
    void nfr08_copy_200Schema() throws Exception {
        String docs = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String copy = "$.paths['/api/groups/{groupId}/lists/{listId}/copy']"
                + ".post.responses['200'].content['*/*'].schema";

        assertThat((String) JsonPath.read(docs, copy + ".$ref")).endsWith("/CopyItemsResponse");
    }

    private static void assertResponses(String docs, String path, String method, String... codes) {
        Map<String, Object> responses = JsonPath.read(docs, "$.paths['" + path + "']." + method + ".responses");
        assertThat(responses).as(method + " " + path).containsOnlyKeys(codes);
        for (String code : codes) {
            if (code.equals("304")) {
                Map<String, Object> notModified = JsonPath.read(docs,
                        "$.paths['" + path + "']." + method + ".responses['304']");
                assertThat(notModified).as(method + " " + path + " 304").doesNotContainKey("content");
            }
            if (code.startsWith("4")) {
                Map<String, Object> content = JsonPath.read(docs,
                        "$.paths['" + path + "']." + method + ".responses['" + code + "'].content");
                assertThat(content).as(method + " " + path + " " + code).containsKey("application/problem+json");
            }
        }
    }
}
