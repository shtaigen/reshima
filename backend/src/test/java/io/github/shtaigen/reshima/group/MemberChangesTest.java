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
 * Members: list, change a role, remove or leave (FR-08, FR-09, FR-10; BR-02, BR-03; ADR-007 steps 3 to 7).
 * Every rejection asserts the full body and an unchanged database, then the request with only that cause
 * removed.
 */
class MemberChangesTest extends GroupApiTest {

    /** An ADMIN who created the group and two MEMBERs who joined one and two minutes later. */
    record Fixture(long group, TestUser admin, TestUser member1, TestUser member2) {
    }

    Fixture fixture() throws Exception {
        TestUser admin = newUser("Admin");
        TestUser member1 = newUser("Member One");
        TestUser member2 = newUser("Member Two");
        long group = createGroup(admin, "Home");
        addMember(group, member1, Role.MEMBER, DEFAULT_NOW.plusSeconds(60));
        addMember(group, member2, Role.MEMBER, DEFAULT_NOW.plusSeconds(120));
        return new Fixture(group, admin, member1, member2);
    }

    // --- 403 (BR-02, step 3) ---

    @Test
    void br02_memberChangesAnotherMembersRole_403_adminSucceeds() throws Exception {
        Fixture f = fixture();
        List<List<Map<String, Object>>> before = state(f.group());

        forbidden(putRole(f.member1(), f.group(), f.member2().id(), Role.ADMIN));
        assertThat(state(f.group())).isEqualTo(before);

        putRole(f.admin(), f.group(), f.member2().id(), Role.ADMIN).andExpect(status().isOk())
                .andExpect(content().json(member(f.member2(), Role.ADMIN, "2026-12-08T10:02:00Z"), JsonCompareMode.STRICT));
        assertThat(roleOf(f.group(), f.member2())).isEqualTo("ADMIN");
    }

    @Test
    void br02_memberPromotesThemself_403_adminPromotingThatMemberSucceeds() throws Exception {
        Fixture f = fixture();
        List<List<Map<String, Object>>> before = state(f.group());

        forbidden(putRole(f.member1(), f.group(), f.member1().id(), Role.ADMIN));
        assertThat(roleOf(f.group(), f.member1())).isEqualTo("MEMBER");
        assertThat(state(f.group())).isEqualTo(before);

        putRole(f.admin(), f.group(), f.member1().id(), Role.ADMIN).andExpect(status().isOk());
        assertThat(roleOf(f.group(), f.member1())).isEqualTo("ADMIN");
    }

    @Test
    void br02_memberRemovesAnotherMember_403_adminSucceeds() throws Exception {
        Fixture f = fixture();
        List<List<Map<String, Object>>> before = state(f.group());

        forbidden(remove(f.member1(), f.group(), f.member2().id()));
        assertThat(state(f.group())).isEqualTo(before);

        remove(f.admin(), f.group(), f.member2().id()).andExpect(status().isNoContent());
        assertThat(roleOf(f.group(), f.member2())).isNull();
    }

    @Test
    void br02_memberTargetsANonMember_403BeforeTheTargetCheck_adminReaches404() throws Exception {
        Fixture f = fixture();
        TestUser outsider = newUser("Outsider");
        List<List<Map<String, Object>>> before = state(f.group());

        forbidden(putRole(f.member1(), f.group(), outsider.id(), Role.ADMIN));
        forbidden(remove(f.member1(), f.group(), outsider.id()));
        assertThat(state(f.group())).isEqualTo(before);

        // The same requests by an ADMIN pass step 3 and reach step 4.
        notFound(putRole(f.admin(), f.group(), outsider.id(), Role.ADMIN));
        notFound(remove(f.admin(), f.group(), outsider.id()));
        assertThat(state(f.group())).isEqualTo(before);
    }

    // --- 404 target (step 4) ---

    @Test
    void adr007_adminTargetsAnExistingUserWhoIsNotAMember_404_memberTargetSucceeds() throws Exception {
        Fixture f = fixture();
        TestUser outsider = newUser("Outsider");
        List<List<Map<String, Object>>> before = state(f.group());

        notFound(putRole(f.admin(), f.group(), outsider.id(), Role.ADMIN));
        notFound(remove(f.admin(), f.group(), outsider.id()));
        assertThat(state(f.group())).isEqualTo(before);

        addMember(f.group(), outsider, Role.MEMBER, DEFAULT_NOW.plusSeconds(180));
        putRole(f.admin(), f.group(), outsider.id(), Role.ADMIN).andExpect(status().isOk());
        remove(f.admin(), f.group(), outsider.id()).andExpect(status().isNoContent());
    }

    // --- 400 role (ADR-007, ADR-005) ---

    @Test
    void adr007_missingNullOrUnknownRole_400WithoutErrors_validRoleSucceeds() throws Exception {
        Fixture f = fixture();
        List<List<Map<String, Object>>> before = state(f.group());

        for (String bad : new String[] {"{}", "{\"role\":null}", "{\"role\":\"OWNER\"}", "{\"role\":\"admin\"}"}) {
            putRoleJson(f.admin(), f.group(), f.member1().id(), bad)
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(content().json(BAD_REQUEST, JsonCompareMode.STRICT));
        }
        assertThat(state(f.group())).isEqualTo(before);

        putRoleJson(f.admin(), f.group(), f.member1().id(), "{\"role\":\"ADMIN\"}").andExpect(status().isOk());
    }

    /**
     * ADR-005 "Wrong JSON types": a number or boolean for an enum is 400. Index 0 is ADMIN, so a coerced
     * {@code {"role":0}} would promote the MEMBER target.
     */
    @Test
    void adr005_numericOrBooleanRole_400WithoutErrors_targetStaysMember_stringRoleSucceeds() throws Exception {
        Fixture f = fixture();
        List<List<Map<String, Object>>> before = state(f.group());

        for (String bad : new String[] {"{\"role\":0}", "{\"role\":true}", "{\"role\":1.0}"}) {
            putRoleJson(f.admin(), f.group(), f.member1().id(), bad)
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(content().json(BAD_REQUEST, JsonCompareMode.STRICT));
        }
        assertThat(roleOf(f.group(), f.member1())).isEqualTo("MEMBER");
        assertThat(state(f.group())).isEqualTo(before);

        putRoleJson(f.admin(), f.group(), f.member1().id(), "{\"role\":\"ADMIN\"}").andExpect(status().isOk());
        assertThat(roleOf(f.group(), f.member1())).isEqualTo("ADMIN");
    }

    /** ADR-005: only the constant names are enum input; a numeric string is an unknown value, not an index. */
    @Test
    void adr005_numericStringRole_400WithoutErrors_targetStaysMember_constantNameSucceeds() throws Exception {
        Fixture f = fixture();
        List<List<Map<String, Object>>> before = state(f.group());

        for (String bad : new String[] {"{\"role\":\"0\"}", "{\"role\":\"1\"}"}) {
            putRoleJson(f.admin(), f.group(), f.member1().id(), bad)
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(content().json(BAD_REQUEST, JsonCompareMode.STRICT));
        }
        assertThat(roleOf(f.group(), f.member1())).isEqualTo("MEMBER");
        assertThat(state(f.group())).isEqualTo(before);

        putRoleJson(f.admin(), f.group(), f.member1().id(), "{\"role\":\"ADMIN\"}").andExpect(status().isOk());
        assertThat(roleOf(f.group(), f.member1())).isEqualTo("ADMIN");
    }

    @Test
    void adr005_nonNumericIds_400WithoutErrors() throws Exception {
        Fixture f = fixture();
        mvc.perform(bearer(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/groups/abc"), f.admin().token()))
                .andExpect(status().isBadRequest())
                .andExpect(content().json(BAD_REQUEST, JsonCompareMode.STRICT));
        mvc.perform(bearer(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .delete("/api/groups/" + f.group() + "/members/abc"), f.admin().token()))
                .andExpect(status().isBadRequest())
                .andExpect(content().json(BAD_REQUEST, JsonCompareMode.STRICT));
        assertThat(roleOf(f.group(), f.member1())).isEqualTo("MEMBER");
    }

    // --- 409 LAST_ADMIN (BR-03, step 6) ---

    @Test
    void br03_onlyAdminDemotesThemself_409_afterPromotingAnotherItSucceeds() throws Exception {
        Fixture f = fixture();
        List<List<Map<String, Object>>> before = state(f.group());

        ResultActions demote = putRole(f.admin(), f.group(), f.admin().id(), Role.MEMBER);
        // The database first, so a missing check shows its effect: the change applied, zero ADMINs.
        assertThat(roleOf(f.group(), f.admin())).isEqualTo("ADMIN");
        assertThat(count("select count(*) from memberships where group_id = ? and role = 'ADMIN'", f.group())).isEqualTo(1);
        assertThat(state(f.group())).isEqualTo(before);
        conflict(demote);

        putRole(f.admin(), f.group(), f.member1().id(), Role.ADMIN).andExpect(status().isOk());
        putRole(f.admin(), f.group(), f.admin().id(), Role.MEMBER).andExpect(status().isOk());
        assertThat(roleOf(f.group(), f.admin())).isEqualTo("MEMBER");
        assertThat(count("select count(*) from memberships where group_id = ? and role = 'ADMIN'", f.group())).isEqualTo(1);
    }

    @Test
    void br03_onlyAdminLeavesWhileOthersRemain_409_afterPromotingAnotherItSucceeds() throws Exception {
        Fixture f = fixture();
        List<List<Map<String, Object>>> before = state(f.group());

        ResultActions leave = remove(f.admin(), f.group(), f.admin().id());
        // The database first, so a missing check shows its effect: the change applied, zero ADMINs.
        assertThat(roleOf(f.group(), f.admin())).isEqualTo("ADMIN");
        assertThat(count("select count(*) from memberships where group_id = ? and role = 'ADMIN'", f.group())).isEqualTo(1);
        assertThat(state(f.group())).isEqualTo(before);
        conflict(leave);

        putRole(f.admin(), f.group(), f.member1().id(), Role.ADMIN).andExpect(status().isOk());
        remove(f.admin(), f.group(), f.admin().id()).andExpect(status().isNoContent());
        assertThat(roleOf(f.group(), f.admin())).isNull();
        assertThat(count("select count(*) from memberships where group_id = ? and role = 'ADMIN'", f.group())).isEqualTo(1);
    }

    @Test
    void br03_onlyMemberLeaves_204_groupMembershipsAndListsDeleted() throws Exception {
        TestUser alone = newUser("Alone");
        long group = createGroup(alone, "Solo");
        assertThat(count("select count(*) from week_lists where group_id = ?", group)).isEqualTo(1);

        remove(alone, group, alone.id()).andExpect(status().isNoContent());

        assertThat(count("select count(*) from groups where id = ?", group)).isZero();
        assertThat(count("select count(*) from memberships where group_id = ?", group)).isZero();
        assertThat(count("select count(*) from week_lists where group_id = ?", group)).isZero();
        notFound(getGroup(alone, group));
    }

    // --- Successful changes ---

    @Test
    void fr09_adminDemotesAnotherAdmin_sameRoleAgainChangesNothing_memberLeaves() throws Exception {
        Fixture f = fixture();
        putRole(f.admin(), f.group(), f.member1().id(), Role.ADMIN).andExpect(status().isOk());

        putRole(f.admin(), f.group(), f.member1().id(), Role.MEMBER).andExpect(status().isOk())
                .andExpect(content().json(member(f.member1(), Role.MEMBER, "2026-12-08T10:01:00Z"), JsonCompareMode.STRICT));
        assertThat(roleOf(f.group(), f.member1())).isEqualTo("MEMBER");

        List<List<Map<String, Object>>> before = state(f.group());
        putRole(f.admin(), f.group(), f.member1().id(), Role.MEMBER).andExpect(status().isOk())
                .andExpect(content().json(member(f.member1(), Role.MEMBER, "2026-12-08T10:01:00Z"), JsonCompareMode.STRICT));
        // Step 5 comes before step 6: the only ADMIN setting ADMIN on themself is 200, not 409.
        putRole(f.admin(), f.group(), f.admin().id(), Role.ADMIN).andExpect(status().isOk());
        assertThat(state(f.group())).isEqualTo(before);

        remove(f.member2(), f.group(), f.member2().id()).andExpect(status().isNoContent());
        assertThat(roleOf(f.group(), f.member2())).isNull();
    }

    @Test
    void fr08_members_exactFields_orderedByJoinedAt_noEmail() throws Exception {
        Fixture f = fixture();
        String expected = "[" + member(f.admin(), Role.ADMIN, "2026-12-08T10:00:00Z") + ","
                + member(f.member1(), Role.MEMBER, "2026-12-08T10:01:00Z") + ","
                + member(f.member2(), Role.MEMBER, "2026-12-08T10:02:00Z") + "]";

        String body = body(getMembers(f.member1(), f.group())
                .andExpect(status().isOk())
                .andExpect(content().json(expected, JsonCompareMode.STRICT))
                .andReturn());
        assertThat(body).doesNotContain("email", "@");
    }

    private static String member(TestUser user, Role role, String joinedAt) {
        return "{\"userId\":%d,\"displayName\":\"%s\",\"role\":\"%s\",\"joinedAt\":\"%s\"}"
                .formatted(user.id(), user.displayName(), role.name(), joinedAt);
    }

    private static void forbidden(ResultActions actions) throws Exception {
        actions.andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(FORBIDDEN, JsonCompareMode.STRICT));
    }

    private static void notFound(ResultActions actions) throws Exception {
        actions.andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(NOT_FOUND, JsonCompareMode.STRICT));
    }

    private static void conflict(ResultActions actions) throws Exception {
        actions.andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(LAST_ADMIN, JsonCompareMode.STRICT));
    }
}
