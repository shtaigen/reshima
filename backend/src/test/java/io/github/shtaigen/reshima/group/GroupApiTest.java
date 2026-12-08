package io.github.shtaigen.reshima.group;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import io.github.shtaigen.reshima.support.ApiTest;
import io.github.shtaigen.reshima.support.TestJwt;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/** Helpers for the groups and members API tests (ADR-007). Users have fresh {@code sub}s; ids come from {@code /api/me}. */
abstract class GroupApiTest extends ApiTest {

    static final String NOT_FOUND = """
            {"title":"Not Found","status":404,"detail":"Not found."}""";
    static final String FORBIDDEN = """
            {"title":"Forbidden","status":403,"detail":"Access is denied."}""";
    static final String BAD_REQUEST = """
            {"title":"Bad Request","status":400,"detail":"The request is invalid."}""";
    static final String LAST_ADMIN = """
            {"title":"Conflict","status":409,"detail":"A group must keep at least one admin.","code":"LAST_ADMIN"}""";
    static final String INTERNAL_ERROR = """
            {"title":"Internal Server Error","status":500,"detail":"An unexpected error occurred."}""";

    static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    JdbcTemplate jdbc;

    record TestUser(String token, long id, String displayName) {
    }

    TestUser newUser(String displayName) throws Exception {
        String token = TestJwt.valid().claim("name", displayName).build();
        String body = mvc.perform(bearer(get("/api/me"), token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return new TestUser(token, ((Number) JsonPath.read(body, "$.id")).longValue(), displayName);
    }

    long createGroup(TestUser user, String name) throws Exception {
        String body = createGroupRequest(user, json(Map.of("name", name)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    ResultActions createGroupRequest(TestUser user, String jsonBody) throws Exception {
        return mvc.perform(bearer(post("/api/groups"), user.token())
                .contentType(MediaType.APPLICATION_JSON).content(jsonBody));
    }

    /** A membership written directly, with any role and time (the join endpoint always writes MEMBER, now). */
    void addMember(long groupId, TestUser user, Role role, Instant joinedAt) {
        jdbc.update("insert into memberships (group_id, user_id, role, joined_at) values (?, ?, ?, ?)",
                groupId, user.id(), role.name(), java.sql.Timestamp.from(joinedAt));
    }

    ResultActions getGroup(TestUser user, long groupId) throws Exception {
        return mvc.perform(bearer(get("/api/groups/" + groupId), user.token()));
    }

    ResultActions getMembers(TestUser user, long groupId) throws Exception {
        return mvc.perform(bearer(get("/api/groups/" + groupId + "/members"), user.token()));
    }

    MockHttpServletRequestBuilder putRoleRequest(TestUser user, long groupId, long targetUserId, String jsonBody) {
        return bearer(put("/api/groups/" + groupId + "/members/" + targetUserId + "/role"), user.token())
                .contentType(MediaType.APPLICATION_JSON).content(jsonBody);
    }

    ResultActions putRole(TestUser user, long groupId, long targetUserId, Role role) throws Exception {
        return mvc.perform(putRoleRequest(user, groupId, targetUserId, roleJson(role)));
    }

    ResultActions putRoleJson(TestUser user, long groupId, long targetUserId, String jsonBody) throws Exception {
        return mvc.perform(putRoleRequest(user, groupId, targetUserId, jsonBody));
    }

    ResultActions remove(TestUser user, long groupId, long targetUserId) throws Exception {
        return mvc.perform(bearer(delete("/api/groups/" + groupId + "/members/" + targetUserId), user.token()));
    }

    static String roleJson(Role role) {
        return "{\"role\":\"" + role.name() + "\"}";
    }

    static String json(Object value) {
        return JSON.writeValueAsString(value);
    }

    static String body(MvcResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    /** The role in the database, or null if the user is not a member. */
    String roleOf(long groupId, TestUser user) {
        List<String> roles = jdbc.queryForList("select role from memberships where group_id = ? and user_id = ?",
                String.class, groupId, user.id());
        return roles.isEmpty() ? null : roles.getFirst();
    }

    /**
     * Everything of the group: the group row, its memberships, its lists and its invites; for "the database
     * did not change".
     */
    List<List<Map<String, Object>>> state(long groupId) {
        return List.of(
                jdbc.queryForList("select * from groups where id = ?", groupId),
                jdbc.queryForList("select * from memberships where group_id = ? order by id", groupId),
                jdbc.queryForList("select * from week_lists where group_id = ? order by id", groupId),
                jdbc.queryForList("select * from invites where group_id = ? order by id", groupId));
    }

    // --- invites (ADR-007) ---

    record CreatedInvite(long id, String code) {
    }

    ResultActions createInviteRequest(TestUser user, long groupId) throws Exception {
        return mvc.perform(bearer(post("/api/groups/" + groupId + "/invites"), user.token()));
    }

    /** Creates an invite through the API; force a code with {@code CODES.force(..)} first if it matters. */
    CreatedInvite createInvite(TestUser user, long groupId) throws Exception {
        String body = createInviteRequest(user, groupId)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return new CreatedInvite(((Number) JsonPath.read(body, "$.id")).longValue(), JsonPath.read(body, "$.code"));
    }

    ResultActions listInvites(TestUser user, long groupId) throws Exception {
        return mvc.perform(bearer(get("/api/groups/" + groupId + "/invites"), user.token()));
    }

    ResultActions revokeInvite(TestUser user, long groupId, long inviteId) throws Exception {
        return mvc.perform(bearer(delete("/api/groups/" + groupId + "/invites/" + inviteId), user.token()));
    }

    MockHttpServletRequestBuilder joinRequest(TestUser user, String jsonBody) {
        return bearer(post("/api/invites/join"), user.token())
                .contentType(MediaType.APPLICATION_JSON).content(jsonBody);
    }

    ResultActions joinJson(TestUser user, String jsonBody) throws Exception {
        return mvc.perform(joinRequest(user, jsonBody));
    }

    ResultActions join(TestUser user, String code) throws Exception {
        return joinJson(user, json(Map.of("code", code)));
    }

    /** A random code nobody used yet (50 bits); all tests share one database. */
    static String randomCode() {
        return RANDOM_CODES.next();
    }

    private static final InviteCodeGenerator RANDOM_CODES = new InviteCodeGenerator();

    static String codeJson(String code) {
        return json(Map.of("code", code));
    }

    /** An invite written directly, for times other than now; returns its id. */
    long insertInvite(long groupId, String code, Instant createdAt, Instant expiresAt, Instant revokedAt) {
        Long id = jdbc.queryForObject("""
                insert into invites (group_id, code, created_by, created_at, expires_at, revoked_at)
                values (?, ?, null, ?, ?, ?) returning id
                """, Long.class, groupId, code, java.sql.Timestamp.from(createdAt), java.sql.Timestamp.from(expiresAt),
                revokedAt == null ? null : java.sql.Timestamp.from(revokedAt));
        return id == null ? 0 : id;
    }

    /** All memberships of the user, in any group. */
    int membershipsOf(TestUser user) {
        return count("select count(*) from memberships where user_id = ?", user.id());
    }

    int count(String sql, Object... args) {
        Integer count = jdbc.queryForObject(sql, Integer.class, args);
        return count == null ? 0 : count;
    }

    Instant instant(String sql, Object... args) {
        OffsetDateTime value = jdbc.queryForObject(sql, OffsetDateTime.class, args);
        return value == null ? null : value.toInstant();
    }
}
