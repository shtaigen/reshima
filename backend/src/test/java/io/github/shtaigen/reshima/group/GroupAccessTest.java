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
 * BR-01: for every group-scoped endpoint a non-member gets exactly the body of a missing group, and the
 * database does not change; a member's same request succeeds (ADR-007).
 */
class GroupAccessTest extends GroupApiTest {

    static final long MISSING = Long.MAX_VALUE;

    @Test
    void br01_getGroup_nonMember404_sameAsMissing_memberOk() throws Exception {
        TestUser admin = newUser("Admin");
        TestUser outsider = newUser("Outsider");
        long group = createGroup(admin, "Private");

        String nonMember = notFound(getGroup(outsider, group));
        String missing = notFound(getGroup(outsider, MISSING));
        assertThat(nonMember).isEqualTo(missing);

        getGroup(admin, group).andExpect(status().isOk())
                .andExpect(content().json("{\"id\":" + group + ",\"name\":\"Private\",\"role\":\"ADMIN\","
                        + DEFAULT_SCHEDULE_JSON + "}", JsonCompareMode.STRICT));
    }

    @Test
    void br01_getMembers_nonMember404_sameAsMissing_memberOk() throws Exception {
        TestUser admin = newUser("Admin");
        TestUser outsider = newUser("Outsider");
        long group = createGroup(admin, "Private");

        assertThat(notFound(getMembers(outsider, group))).isEqualTo(notFound(getMembers(outsider, MISSING)));

        getMembers(admin, group).andExpect(status().isOk())
                .andExpect(content().json("[{\"userId\":" + admin.id() + "}]", JsonCompareMode.LENIENT));
    }

    @Test
    void br01_putRole_nonMember404_sameAsMissing_nothingChanges_memberOk() throws Exception {
        TestUser admin = newUser("Admin");
        TestUser member = newUser("Member");
        TestUser outsider = newUser("Outsider");
        long group = createGroup(admin, "Private");
        addMember(group, member, Role.MEMBER, DEFAULT_NOW.plusSeconds(60));
        List<List<Map<String, Object>>> before = state(group);

        String nonMember = notFound(putRole(outsider, group, member.id(), Role.ADMIN));
        String missing = notFound(putRole(outsider, MISSING, member.id(), Role.ADMIN));
        assertThat(nonMember).isEqualTo(missing);
        assertThat(state(group)).isEqualTo(before);

        putRole(admin, group, member.id(), Role.ADMIN).andExpect(status().isOk());
        assertThat(roleOf(group, member)).isEqualTo("ADMIN");
    }

    @Test
    void br01_deleteMember_nonMember404_sameAsMissing_nothingChanges_memberOk() throws Exception {
        TestUser admin = newUser("Admin");
        TestUser member = newUser("Member");
        TestUser outsider = newUser("Outsider");
        long group = createGroup(admin, "Private");
        addMember(group, member, Role.MEMBER, DEFAULT_NOW.plusSeconds(60));
        List<List<Map<String, Object>>> before = state(group);

        String nonMember = notFound(remove(outsider, group, member.id()));
        String missing = notFound(remove(outsider, MISSING, member.id()));
        assertThat(nonMember).isEqualTo(missing);
        // Leaving a group one is not in is a 404 too.
        notFound(remove(outsider, group, outsider.id()));
        assertThat(state(group)).isEqualTo(before);

        remove(admin, group, member.id()).andExpect(status().isNoContent());
        assertThat(roleOf(group, member)).isNull();
    }

    @Test
    void br01_removedMember_gets404Afterwards() throws Exception {
        TestUser admin = newUser("Admin");
        TestUser member = newUser("Member");
        long group = createGroup(admin, "Private");
        addMember(group, member, Role.MEMBER, DEFAULT_NOW.plusSeconds(60));
        getGroup(member, group).andExpect(status().isOk());
        getMembers(member, group).andExpect(status().isOk());

        remove(admin, group, member.id()).andExpect(status().isNoContent());

        notFound(getGroup(member, group));
        notFound(getMembers(member, group));
        notFound(remove(member, group, member.id()));
    }

    /** Asserts the fixed 404 body (STRICT) and returns it. */
    private static String notFound(ResultActions actions) throws Exception {
        return body(actions.andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(NOT_FOUND, JsonCompareMode.STRICT))
                .andReturn());
    }
}
