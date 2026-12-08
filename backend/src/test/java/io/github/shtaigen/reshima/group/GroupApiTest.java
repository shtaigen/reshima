package io.github.shtaigen.reshima.group;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import io.github.shtaigen.reshima.support.DataApiTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Helpers for the groups, members and invites API tests (ADR-007). Users, groups, {@code state(..)}, the
 * Problem Details bodies and the lock test tools are in {@link DataApiTest}.
 */
abstract class GroupApiTest extends DataApiTest {

    static final String LAST_ADMIN = """
            {"title":"Conflict","status":409,"detail":"A group must keep at least one admin.","code":"LAST_ADMIN"}""";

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

    /** The role in the database, or null if the user is not a member. */
    String roleOf(long groupId, TestUser user) {
        List<String> roles = jdbc.queryForList("select role from memberships where group_id = ? and user_id = ?",
                String.class, groupId, user.id());
        return roles.isEmpty() ? null : roles.getFirst();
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
}
