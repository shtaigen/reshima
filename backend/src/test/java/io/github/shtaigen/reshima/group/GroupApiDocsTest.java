package io.github.shtaigen.reshima.group;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** NFR-08: every groups, members and invites operation lists its 4xx responses as Problem Details. */
@SuppressWarnings("unchecked")
class GroupApiDocsTest extends GroupApiTest {

    @Test
    void nfr08_everyOperationListsIts4xx() throws Exception {
        String docs = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertResponses(docs, "/api/groups", "post", "201", "400", "401");
        assertResponses(docs, "/api/groups", "get", "200", "401");
        assertResponses(docs, "/api/groups/{groupId}", "get", "200", "400", "401", "404");
        assertResponses(docs, "/api/groups/{groupId}", "put", "200", "400", "401", "403", "404");
        assertResponses(docs, "/api/groups/{groupId}/members", "get", "200", "400", "401", "404");
        assertResponses(docs, "/api/groups/{groupId}/members/{userId}/role", "put", "200", "400", "401", "403", "404", "409");
        assertResponses(docs, "/api/groups/{groupId}/members/{userId}", "delete", "204", "400", "401", "403", "404", "409");
        assertResponses(docs, "/api/groups/{groupId}/invites", "post", "201", "400", "401", "403", "404");
        assertResponses(docs, "/api/groups/{groupId}/invites", "get", "200", "400", "401", "403", "404");
        assertResponses(docs, "/api/groups/{groupId}/invites/{inviteId}", "delete", "204", "400", "401", "403", "404");
        assertResponses(docs, "/api/invites/join", "post", "200", "400", "401", "404");
        assertThat(docs).doesNotContain("CurrentUser", "currentUser");
    }

    /**
     * NFR-08 for ADR-007 "Group settings": one group schema for every group response, the day as an inline enum,
     * the time with its pattern, an example zone; the same in the request body.
     */
    @Test
    void nfr08_groupSchema_dayEnum_timePattern_zoneExample() throws Exception {
        String docs = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> days = List.of("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY");

        for (String schema : new String[] {"GroupResponse", "UpdateGroupRequest"}) {
            String properties = "$.components.schemas." + schema + ".properties";
            assertThat((List<String>) JsonPath.read(docs, properties + ".closeDayOfWeek.enum"))
                    .as(schema).containsExactlyElementsOf(days);
            assertThat((Map<String, Object>) JsonPath.read(docs, properties + ".closeDayOfWeek"))
                    .as(schema).doesNotContainKey("$ref");
            assertThat((String) JsonPath.read(docs, properties + ".closeLocalTime.pattern"))
                    .as(schema).isEqualTo("^([01][0-9]|2[0-3]):[0-5][0-9]$");
            assertThat((String) JsonPath.read(docs, properties + ".closeLocalTime.example")).isEqualTo("22:00");
            assertThat((String) JsonPath.read(docs, properties + ".timeZone.example")).isEqualTo("Asia/Jerusalem");
        }
        assertThat((Map<String, Object>) JsonPath.read(docs, "$.components.schemas.GroupResponse.properties"))
                .containsOnlyKeys("id", "name", "role", "closeDayOfWeek", "closeLocalTime", "timeZone");

        String put = "$.paths['/api/groups/{groupId}'].put";
        assertThat((String) JsonPath.read(docs, put + ".responses['200'].content['*/*'].schema.$ref"))
                .endsWith("/GroupResponse");
        assertThat((String) JsonPath.read(docs, put + ".requestBody.content['application/json'].schema.$ref"))
                .endsWith("/UpdateGroupRequest");
        assertThat((String) JsonPath.read(docs,
                "$.paths['/api/groups/{groupId}'].get.responses['200'].content['*/*'].schema.$ref"))
                .endsWith("/GroupResponse");
        assertThat((String) JsonPath.read(docs,
                "$.paths['/api/groups'].get.responses['200'].content['*/*'].schema.items.$ref"))
                .endsWith("/GroupResponse");
        assertThat((String) JsonPath.read(docs,
                "$.paths['/api/invites/join'].post.responses['200'].content['*/*'].schema.$ref"))
                .endsWith("/GroupResponse");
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
