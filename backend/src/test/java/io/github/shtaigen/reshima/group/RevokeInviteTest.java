package io.github.shtaigen.reshima.group;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.ResultActions;

/** FR-06 revoke (ADR-007): 204, idempotent, scoped to the group in the path. */
class RevokeInviteTest extends GroupApiTest {

    static final String METHOD_NOT_ALLOWED = """
            {"title":"Method Not Allowed","status":405,"detail":"Method not allowed."}""";

    @Test
    void fr06_revoke_204_revokedAtIsNow_andTheInviteIsNoLongerListed() throws Exception {
        TestUser admin = newUser("Admin");
        long group = createGroup(admin, "Home");
        CreatedInvite invite = createInvite(admin, group);
        CLOCK.set(DEFAULT_NOW.plusSeconds(60).plusNanos(987_654_321));

        revokeInvite(admin, group, invite.id()).andExpect(status().isNoContent())
                .andExpect(content().string(""));

        assertThat(instant("select revoked_at from invites where id = ?", invite.id()))
                .isEqualTo(DEFAULT_NOW.plusSeconds(60).plusNanos(987_654_000));
        listInvites(admin, group).andExpect(content().json("[]", JsonCompareMode.STRICT));
    }

    @Test
    void adr007_revokeAgain_204_theFirstRevokedAtStays() throws Exception {
        TestUser admin = newUser("Admin");
        long group = createGroup(admin, "Home");
        CreatedInvite invite = createInvite(admin, group);
        CLOCK.set(DEFAULT_NOW.plusSeconds(60));
        revokeInvite(admin, group, invite.id()).andExpect(status().isNoContent());
        List<List<Map<String, Object>>> before = state(group);

        CLOCK.set(DEFAULT_NOW.plusSeconds(120));
        revokeInvite(admin, group, invite.id()).andExpect(status().isNoContent());

        assertThat(state(group)).isEqualTo(before);
        assertThat(instant("select revoked_at from invites where id = ?", invite.id()))
                .isEqualTo(DEFAULT_NOW.plusSeconds(60));
    }

    @Test
    void adr007_revokeAnExpiredInvite_204_revokedAtSet() throws Exception {
        TestUser admin = newUser("Admin");
        long group = createGroup(admin, "Home");
        long expired = insertInvite(group, randomCode(), DEFAULT_NOW.minus(Duration.ofDays(8)),
                DEFAULT_NOW.minus(Duration.ofDays(1)), null);

        revokeInvite(admin, group, expired).andExpect(status().isNoContent());

        assertThat(instant("select revoked_at from invites where id = ?", expired)).isEqualTo(DEFAULT_NOW);
    }

    /** The caller is ADMIN in both groups; the invite id of group B under group A's path is not found. */
    @Test
    void adr007_anotherGroupsInviteId_404_thatInviteUnchanged_ownInviteSucceeds() throws Exception {
        TestUser admin = newUser("Admin");
        long groupA = createGroup(admin, "A");
        long groupB = createGroup(admin, "B");
        CreatedInvite inviteA = createInvite(admin, groupA);
        CreatedInvite inviteB = createInvite(admin, groupB);
        List<List<Map<String, Object>>> beforeA = state(groupA);
        List<List<Map<String, Object>>> beforeB = state(groupB);

        notFound(revokeInvite(admin, groupA, inviteB.id()));
        assertThat(state(groupA)).isEqualTo(beforeA);
        assertThat(state(groupB)).isEqualTo(beforeB);
        assertThat(instant("select revoked_at from invites where id = ?", inviteB.id())).isNull();

        revokeInvite(admin, groupA, inviteA.id()).andExpect(status().isNoContent());
        revokeInvite(admin, groupB, inviteB.id()).andExpect(status().isNoContent());
        assertThat(instant("select revoked_at from invites where id = ?", inviteB.id())).isEqualTo(DEFAULT_NOW);
    }

    @Test
    void adr007_missingInviteId_adminGets404() throws Exception {
        TestUser admin = newUser("Admin");
        long group = createGroup(admin, "Home");
        List<List<Map<String, Object>>> before = state(group);

        notFound(revokeInvite(admin, group, Long.MAX_VALUE));
        assertThat(state(group)).isEqualTo(before);
    }

    /** There is no GET of one invite (ADR-007): GET on the Location is 405. */
    @Test
    void adr007_getOnTheLocation_405() throws Exception {
        TestUser admin = newUser("Admin");
        long group = createGroup(admin, "Home");
        CreatedInvite invite = createInvite(admin, group);

        mvc.perform(bearer(get("/api/groups/" + group + "/invites/" + invite.id()), admin.token()))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(METHOD_NOT_ALLOWED, JsonCompareMode.STRICT));
    }

    /** Order of errors: 400 (non-numeric id) first (ADR-007, ADR-005). */
    @Test
    void adr005_nonNumericIds_400WithoutErrors() throws Exception {
        TestUser admin = newUser("Admin");
        long group = createGroup(admin, "Home");
        CreatedInvite invite = createInvite(admin, group);
        List<List<Map<String, Object>>> before = state(group);

        badRequest(mvc.perform(bearer(post("/api/groups/abc/invites"), admin.token())));
        badRequest(mvc.perform(bearer(get("/api/groups/abc/invites"), admin.token())));
        badRequest(mvc.perform(bearer(delete("/api/groups/abc/invites/" + invite.id()), admin.token())));
        badRequest(mvc.perform(bearer(delete("/api/groups/" + group + "/invites/abc"), admin.token())));
        assertThat(state(group)).isEqualTo(before);

        revokeInvite(admin, group, invite.id()).andExpect(status().isNoContent());
    }

    private static void notFound(ResultActions actions) throws Exception {
        actions.andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(NOT_FOUND, JsonCompareMode.STRICT));
    }

    private static void badRequest(ResultActions actions) throws Exception {
        actions.andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(BAD_REQUEST, JsonCompareMode.STRICT));
    }
}
