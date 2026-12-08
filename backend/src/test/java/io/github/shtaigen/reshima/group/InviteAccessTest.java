package io.github.shtaigen.reshima.group;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.ResultActions;

/**
 * BR-01 and BR-02 for create, list and revoke (ADR-007): a non-member gets exactly the body of a missing
 * group; a MEMBER gets 403 (before the invite lookup); an ADMIN's same request succeeds. The database does
 * not change on a rejection.
 */
class InviteAccessTest extends GroupApiTest {

    static final long MISSING = Long.MAX_VALUE;

    /** An ADMIN, a MEMBER and an outsider; the group has one invite. */
    record Fixture(long group, TestUser admin, TestUser member, TestUser outsider, CreatedInvite invite) {
    }

    Fixture fixture() throws Exception {
        TestUser admin = newUser("Admin");
        TestUser member = newUser("Member");
        TestUser outsider = newUser("Outsider");
        long group = createGroup(admin, "Private");
        addMember(group, member, Role.MEMBER, DEFAULT_NOW.plusSeconds(60));
        return new Fixture(group, admin, member, outsider, createInvite(admin, group));
    }

    // --- 404 (BR-01) ---

    @Test
    void br01_create_nonMember404_sameAsMissing_nothingWritten_adminSucceeds() throws Exception {
        Fixture f = fixture();
        List<List<Map<String, Object>>> before = state(f.group());

        assertThat(notFound(createInviteRequest(f.outsider(), f.group())))
                .isEqualTo(notFound(createInviteRequest(f.outsider(), MISSING)));
        assertThat(state(f.group())).isEqualTo(before);

        createInviteRequest(f.admin(), f.group()).andExpect(status().isCreated());
    }

    @Test
    void br01_list_nonMember404_sameAsMissing_adminSucceeds() throws Exception {
        Fixture f = fixture();

        assertThat(notFound(listInvites(f.outsider(), f.group())))
                .isEqualTo(notFound(listInvites(f.outsider(), MISSING)));

        listInvites(f.admin(), f.group()).andExpect(status().isOk())
                .andExpect(content().json("[{\"id\":" + f.invite().id() + "}]", JsonCompareMode.LENIENT));
    }

    @Test
    void br01_revoke_nonMember404_sameAsMissing_nothingChanges_adminSucceeds() throws Exception {
        Fixture f = fixture();
        List<List<Map<String, Object>>> before = state(f.group());

        assertThat(notFound(revokeInvite(f.outsider(), f.group(), f.invite().id())))
                .isEqualTo(notFound(revokeInvite(f.outsider(), MISSING, f.invite().id())));
        assertThat(state(f.group())).isEqualTo(before);

        revokeInvite(f.admin(), f.group(), f.invite().id()).andExpect(status().isNoContent());
    }

    // --- 403 (BR-02) ---

    @Test
    void br02_memberCreates_403_nothingWritten_adminSucceeds() throws Exception {
        Fixture f = fixture();
        List<List<Map<String, Object>>> before = state(f.group());

        forbidden(createInviteRequest(f.member(), f.group()));
        assertThat(state(f.group())).isEqualTo(before);

        createInviteRequest(f.admin(), f.group()).andExpect(status().isCreated());
        assertThat(count("select count(*) from invites where group_id = ?", f.group())).isEqualTo(2);
    }

    /** A MEMBER sees no codes: whoever sees a code can invite (ADR-007). */
    @Test
    void br02_memberLists_403_adminSucceeds() throws Exception {
        Fixture f = fixture();

        forbidden(listInvites(f.member(), f.group()));

        listInvites(f.admin(), f.group()).andExpect(status().isOk())
                .andExpect(content().json("[{\"id\":" + f.invite().id() + ",\"code\":\"" + f.invite().code() + "\"}]",
                        JsonCompareMode.LENIENT));
    }

    @Test
    void br02_memberRevokes_403_nothingChanges_adminSucceeds() throws Exception {
        Fixture f = fixture();
        List<List<Map<String, Object>>> before = state(f.group());

        forbidden(revokeInvite(f.member(), f.group(), f.invite().id()));
        assertThat(state(f.group())).isEqualTo(before);
        assertThat(instant("select revoked_at from invites where id = ?", f.invite().id())).isNull();

        revokeInvite(f.admin(), f.group(), f.invite().id()).andExpect(status().isNoContent());
        assertThat(instant("select revoked_at from invites where id = ?", f.invite().id())).isEqualTo(DEFAULT_NOW);
    }

    /** Order of errors (ADR-007): 403 before the invite lookup's 404. */
    @Test
    void br02_memberRevokesAMissingInvite_403BeforeThe404_adminGets404() throws Exception {
        Fixture f = fixture();
        List<List<Map<String, Object>>> before = state(f.group());

        forbidden(revokeInvite(f.member(), f.group(), MISSING));
        notFound(revokeInvite(f.admin(), f.group(), MISSING));
        assertThat(state(f.group())).isEqualTo(before);
    }

    private static String notFound(ResultActions actions) throws Exception {
        return body(actions.andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(NOT_FOUND, JsonCompareMode.STRICT))
                .andReturn());
    }

    private static void forbidden(ResultActions actions) throws Exception {
        actions.andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(FORBIDDEN, JsonCompareMode.STRICT));
    }
}
