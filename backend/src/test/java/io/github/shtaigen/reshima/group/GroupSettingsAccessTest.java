package io.github.shtaigen.reshima.group;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Access to {@code PUT /api/groups/{groupId}} (BR-01, BR-02; ADR-007 "Group settings", order of errors:
 * 400 field checks → 404 → 403): a non-member gets the same 404 as a missing group, a MEMBER gets 403, nothing
 * is written; the ADMIN's same request succeeds.
 */
class GroupSettingsAccessTest extends GroupApiTest {

    static final long MISSING = Long.MAX_VALUE;
    static final String BODY = settingsJson("Changed", "MONDAY", "07:30", "Asia/Jerusalem");

    record Fixture(long group, TestUser admin, TestUser member, TestUser outsider) {
    }

    Fixture fixture() throws Exception {
        TestUser admin = newUser("Admin");
        TestUser member = newUser("Member");
        TestUser outsider = newUser("Outsider");
        long group = createGroup(admin, "Private");
        addMember(group, member, Role.MEMBER, DEFAULT_NOW.plusSeconds(60));
        return new Fixture(group, admin, member, outsider);
    }

    private static String problem(ResultActions actions, int status, String body) throws Exception {
        return body(actions.andExpect(status().is(status))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(body, JsonCompareMode.STRICT))
                .andReturn());
    }

    @Test
    void br01_nonMember404_sameAsMissing_nothingWritten_adminOk() throws Exception {
        Fixture f = fixture();
        Map<String, Object> before = groupRow(f.group());

        String nonMember = problem(putSettings(f.outsider(), f.group(), BODY), 404, NOT_FOUND);
        String missing = problem(putSettings(f.outsider(), MISSING, BODY), 404, NOT_FOUND);
        assertThat(nonMember).isEqualTo(missing);
        assertThat(groupRow(f.group())).isEqualTo(before);

        putSettings(f.admin(), f.group(), BODY).andExpect(status().isOk());
        assertThat(groupRow(f.group())).containsEntry("name", "Changed");
    }

    @Test
    void br02_member403_nothingWritten_adminOk() throws Exception {
        Fixture f = fixture();
        Map<String, Object> before = groupRow(f.group());

        problem(putSettings(f.member(), f.group(), BODY), 403, FORBIDDEN);
        assertThat(groupRow(f.group())).isEqualTo(before);

        putSettings(f.admin(), f.group(), BODY).andExpect(status().isOk());
    }

    /** Field checks come before any query: a non-member with a bad time gets the 400, not the 404. */
    @Test
    void adr007_order_fieldChecksBefore404() throws Exception {
        Fixture f = fixture();
        Map<String, Object> before = groupRow(f.group());

        problem(putSettings(f.outsider(), f.group(), settingsJson("Changed", "MONDAY", "7:30", "Asia/Jerusalem")), 400,
                """
                {"title":"Bad Request","status":400,"detail":"The request is invalid.",\
                "errors":[{"field":"closeLocalTime","message":"must be a time in HH:mm format"}]}""");
        assertThat(groupRow(f.group())).isEqualTo(before);
        problem(putSettings(f.outsider(), f.group(), BODY), 404, NOT_FOUND);
    }

    /** Field checks before 403: a MEMBER with a bad zone gets the 400. */
    @Test
    void adr007_order_fieldChecksBefore403() throws Exception {
        Fixture f = fixture();
        Map<String, Object> before = groupRow(f.group());

        problem(putSettings(f.member(), f.group(), settingsJson("Changed", "MONDAY", "07:30", "+02:00")), 400,
                """
                {"title":"Bad Request","status":400,"detail":"The request is invalid.",\
                "errors":[{"field":"timeZone","message":"must be a known time zone"}]}""");
        assertThat(groupRow(f.group())).isEqualTo(before);
        problem(putSettings(f.member(), f.group(), BODY), 403, FORBIDDEN);
    }

    /** 404 before 403: a MEMBER of another group addressing this one gets 404 (BR-01), not 403. */
    @Test
    void br01_memberOfAnotherGroup_404Not403() throws Exception {
        Fixture f = fixture();
        long other = createGroup(f.admin(), "Other");
        addMember(other, f.outsider(), Role.MEMBER, DEFAULT_NOW.plusSeconds(60));
        Map<String, Object> before = groupRow(f.group());

        problem(putSettings(f.outsider(), f.group(), BODY), 404, NOT_FOUND);
        problem(putSettings(f.outsider(), other, BODY), 403, FORBIDDEN);
        assertThat(groupRow(f.group())).isEqualTo(before);
    }

    @Test
    void br01_removedMember_404() throws Exception {
        Fixture f = fixture();
        problem(putSettings(f.member(), f.group(), BODY), 403, FORBIDDEN);
        remove(f.admin(), f.group(), f.member().id()).andExpect(status().isNoContent());
        Map<String, Object> before = groupRow(f.group());

        problem(putSettings(f.member(), f.group(), BODY), 404, NOT_FOUND);
        assertThat(groupRow(f.group())).isEqualTo(before);
    }
}
