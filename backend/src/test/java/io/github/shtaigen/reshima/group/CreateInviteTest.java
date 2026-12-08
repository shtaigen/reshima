package io.github.shtaigen.reshima.group;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MvcResult;

/** FR-06 create (ADR-007): the response, the row, code collisions and the cascade with the group. */
class CreateInviteTest extends GroupApiTest {

    @Test
    void fr06_adminCreates_201_location_bodyFields_row() throws Exception {
        TestUser admin = newUser("Admin");
        long group = createGroup(admin, "Home");
        String code = randomCode();
        CODES.force(code);
        CLOCK.set(DEFAULT_NOW.plusNanos(123_456_789));

        MvcResult result = createInviteRequest(admin, group).andExpect(status().isCreated()).andReturn();

        long id = jdbc.queryForObject("select id from invites where code = ?", Long.class, code);
        assertThat(result.getResponse().getHeader("Location")).isEqualTo("/api/groups/" + group + "/invites/" + id);
        JSONAssert.assertEquals("{\"id\":" + id + ",\"code\":\"" + code + "\","
                + "\"createdAt\":\"2026-12-08T10:00:00.123456Z\",\"expiresAt\":\"2026-12-15T10:00:00.123456Z\"}",
                body(result), true);

        Map<String, Object> row = jdbc.queryForMap("select * from invites where id = ?", id);
        assertThat(row.get("group_id")).isEqualTo(group);
        assertThat(row.get("created_by")).isEqualTo(admin.id());
        assertThat(row.get("revoked_at")).isNull();
        assertThat(instant("select created_at from invites where id = ?", id))
                .isEqualTo(DEFAULT_NOW.plusNanos(123_456_000));
        assertThat(instant("select expires_at from invites where id = ?", id))
                .isEqualTo(DEFAULT_NOW.plusNanos(123_456_000).plus(java.time.Duration.ofHours(168)));
    }

    @Test
    void adr007_aRequestBodyIsIgnored() throws Exception {
        TestUser admin = newUser("Admin");
        long group = createGroup(admin, "Home");
        String code = randomCode();
        CODES.force(code);

        mvc.perform(bearer(post("/api/groups/" + group + "/invites"), admin.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + randomCode() + "\",\"expiresAt\":\"2030-01-01T00:00:00Z\"}"))
                .andExpect(status().isCreated())
                .andExpect(content().json("{\"code\":\"" + code + "\",\"expiresAt\":\"2026-12-15T10:00:00Z\"}",
                        JsonCompareMode.LENIENT));
    }

    /** Codes are unique across all invites (ADR-007): the taken code is skipped, the next one is used. */
    @Test
    void adr007_firstCodeTaken_secondCodeUsed_oneNewRow() throws Exception {
        TestUser admin = newUser("Admin");
        long other = createGroup(admin, "Other");
        long group = createGroup(admin, "Home");
        String taken = randomCode();
        CODES.force(taken);
        createInvite(admin, other);
        String fresh = randomCode();
        CODES.force(taken, fresh);

        CreatedInvite invite = createInvite(admin, group);

        assertThat(invite.code()).isEqualTo(fresh);
        assertThat(count("select count(*) from invites where group_id = ?", group)).isEqualTo(1);
        assertThat(count("select count(*) from invites where code = ?", taken)).isEqualTo(1);
        assertThat(count("select count(*) from invites where code = ? and group_id = ?", taken, other)).isEqualTo(1);
    }

    /** Three taken codes → the catch-all 500 with its fixed body, nothing inserted (ADR-007, ADR-005). */
    @Test
    void adr007_threeCodesTaken_500_noRow_aFreeCodeSucceeds() throws Exception {
        TestUser admin = newUser("Admin");
        long other = createGroup(admin, "Other");
        long group = createGroup(admin, "Home");
        String taken = randomCode();
        CODES.force(taken);
        createInvite(admin, other);
        List<List<Map<String, Object>>> before = state(group);
        CODES.force(taken, taken, taken);

        createInviteRequest(admin, group)
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(INTERNAL_ERROR, JsonCompareMode.STRICT));
        assertThat(state(group)).isEqualTo(before);

        CODES.force(taken, taken);
        createInvite(admin, group);
        assertThat(count("select count(*) from invites where group_id = ?", group)).isEqualTo(1);
    }

    /** BR-03 / ADR-003: the only member leaves, the group is deleted and its invites with it. */
    @Test
    void br03_onlyMemberLeaves_invitesAreDeletedWithTheGroup() throws Exception {
        TestUser admin = newUser("Admin");
        long group = createGroup(admin, "Home");
        createInvite(admin, group);
        insertInvite(group, randomCode(), DEFAULT_NOW, DEFAULT_NOW, DEFAULT_NOW);
        assertThat(count("select count(*) from invites where group_id = ?", group)).isEqualTo(2);

        remove(admin, group, admin.id()).andExpect(status().isNoContent());

        assertThat(count("select count(*) from groups where id = ?", group)).isZero();
        assertThat(count("select count(*) from invites where group_id = ?", group)).isZero();
    }
}
