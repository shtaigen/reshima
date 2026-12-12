package io.github.shtaigen.reshima.group;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;

/**
 * {@code PUT /api/groups/{groupId}}: FR-11, BR-02, BR-10, BR-16, NFR-05 (ADR-007 "Group settings"). Success
 * paths, the same values without a write, and the new group shape in every group response.
 */
class GroupSettingsTest extends GroupApiTest {

    record Fixture(long group, TestUser admin) {
    }

    Fixture fixture(String name) throws Exception {
        TestUser admin = newUser("Admin");
        return new Fixture(createGroup(admin, name), admin);
    }

    /** 200 with the exact body, and the stored row: every column, {@code created_at} and {@code version} unchanged. */
    private void assertChanged(Fixture f, String body, String name, String day, String time, String zone)
            throws Exception {
        Map<String, Object> before = groupRow(f.group());

        putSettings(f.admin(), f.group(), body)
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(content().json(groupJson(f.group(), name, Role.ADMIN, day, time, zone),
                        JsonCompareMode.STRICT));

        Map<String, Object> after = groupRow(f.group());
        assertThat(after).containsEntry("id", f.group()).containsEntry("name", name)
                .containsEntry("close_day_of_week", day).containsEntry("close_local_time", time + ":00")
                .containsEntry("time_zone", zone).containsEntry("version", 0L)
                .containsEntry("created_at", before.get("created_at"));
        assertThat(after.get("xmin")).isNotEqualTo(before.get("xmin"));
        assertThat(instant("select created_at from groups where id = ?", f.group())).isEqualTo(DEFAULT_NOW);
    }

    @Test
    void fr11_nameAlone_200_storedStripped() throws Exception {
        Fixture f = fixture("Home");
        assertChanged(f, settingsJson("  New name \t", "SATURDAY", "22:00", "Asia/Jerusalem"),
                "New name", "SATURDAY", "22:00", "Asia/Jerusalem");
    }

    @Test
    void fr11_dayAlone_200() throws Exception {
        Fixture f = fixture("Home");
        assertChanged(f, settingsJson("Home", "FRIDAY", "22:00", "Asia/Jerusalem"),
                "Home", "FRIDAY", "22:00", "Asia/Jerusalem");
    }

    @Test
    void fr11_timeAlone_200_secondsZero() throws Exception {
        Fixture f = fixture("Home");
        assertChanged(f, settingsJson("Home", "SATURDAY", "07:05", "Asia/Jerusalem"),
                "Home", "SATURDAY", "07:05", "Asia/Jerusalem");
    }

    @Test
    void fr11_zoneAlone_200() throws Exception {
        Fixture f = fixture("Home");
        assertChanged(f, settingsJson("Home", "SATURDAY", "22:00", "America/New_York"),
                "Home", "SATURDAY", "22:00", "America/New_York");
    }

    @Test
    void fr11_allFour_200() throws Exception {
        Fixture f = fixture("Home");
        assertChanged(f, settingsJson("Cottage", "MONDAY", "00:00", "Europe/Moscow"),
                "Cottage", "MONDAY", "00:00", "Europe/Moscow");
    }

    /** ADR-007 step 4: the stored values again → 200 with the group, nothing written ({@code xmin} unchanged). */
    @Test
    void adr007_sameValues_defaults_200_noWrite() throws Exception {
        Fixture f = fixture("Home");
        Map<String, Object> before = groupRow(f.group());

        putSettings(f.admin(), f.group(), defaultsJson("Home"))
                .andExpect(status().isOk())
                .andExpect(content().json(groupJson(f.group(), "Home", Role.ADMIN, "SATURDAY", "22:00",
                        "Asia/Jerusalem"), JsonCompareMode.STRICT));

        assertThat(groupRow(f.group())).isEqualTo(before);
    }

    /** The name is compared after {@code strip()}: surrounding spaces are not a change. */
    @Test
    void adr007_sameValues_nameWithSurroundingSpaces_200_noWrite() throws Exception {
        Fixture f = fixture("Home");
        Map<String, Object> before = groupRow(f.group());

        putSettings(f.admin(), f.group(), defaultsJson("  Home "))
                .andExpect(status().isOk())
                .andExpect(content().json(groupJson(f.group(), "Home", Role.ADMIN, "SATURDAY", "22:00",
                        "Asia/Jerusalem"), JsonCompareMode.STRICT));

        assertThat(groupRow(f.group())).isEqualTo(before);
    }

    @Test
    void adr007_sameValuesAfterAChange_200_noWrite() throws Exception {
        Fixture f = fixture("Home");
        String changed = settingsJson("Cottage", "SUNDAY", "09:15", "America/New_York");
        putSettings(f.admin(), f.group(), changed).andExpect(status().isOk());
        Map<String, Object> before = groupRow(f.group());

        putSettings(f.admin(), f.group(), changed)
                .andExpect(status().isOk())
                .andExpect(content().json(groupJson(f.group(), "Cottage", Role.ADMIN, "SUNDAY", "09:15",
                        "America/New_York"), JsonCompareMode.STRICT));

        assertThat(groupRow(f.group())).isEqualTo(before);
    }

    /** Only a change of case is a change of the name (BR-16 stores the name as typed). */
    @Test
    void br16_changeOfCaseOnly_isAChange() throws Exception {
        Fixture f = fixture("Home");
        assertChanged(f, defaultsJson("HOME"), "HOME", "SATURDAY", "22:00", "Asia/Jerusalem");
    }

    @Test
    void fr11_getAfterChange_showsStoredSchedule() throws Exception {
        Fixture f = fixture("Home");
        putSettings(f.admin(), f.group(), settingsJson("Home", "TUESDAY", "18:45", "UTC")).andExpect(status().isOk());

        getGroup(f.admin(), f.group()).andExpect(status().isOk())
                .andExpect(content().json(groupJson(f.group(), "Home", Role.ADMIN, "TUESDAY", "18:45", "UTC"),
                        JsonCompareMode.STRICT));
    }

    /** NFR-05: {@code GET /api/groups} orders by the new name; every element has the new shape. */
    @Test
    void nfr05_listOrdersByTheNewName_newShape() throws Exception {
        TestUser user = newUser("Lister");
        long zeta = createGroup(user, "Zeta");
        long middle = createGroup(user, "Middle");

        putSettings(user, zeta, settingsJson("Alpha", "WEDNESDAY", "06:30", "Europe/London"))
                .andExpect(status().isOk());

        String expected = "[" + groupJson(zeta, "Alpha", Role.ADMIN, "WEDNESDAY", "06:30", "Europe/London") + ","
                + groupJson(middle, "Middle", Role.ADMIN, "SATURDAY", "22:00", "Asia/Jerusalem") + "]";
        mvc.perform(bearer(get("/api/groups"), user.token()))
                .andExpect(status().isOk())
                .andExpect(content().json(expected, JsonCompareMode.STRICT));
    }

    @Test
    void fr04_createReturnsTheDefaults() throws Exception {
        TestUser user = newUser("Creator");
        String body = body(createGroupRequest(user, json(Map.of("name", "Fresh"))).andExpect(status().isCreated())
                .andReturn());
        long id = ((Number) com.jayway.jsonpath.JsonPath.read(body, "$.id")).longValue();
        org.skyscreamer.jsonassert.JSONAssert.assertEquals(
                groupJson(id, "Fresh", Role.ADMIN, "SATURDAY", "22:00", "Asia/Jerusalem"), body, true);
    }

    /** FR-07: join returns the group as stored, with the changed schedule. */
    @Test
    void fr07_joinReturnsTheStoredSchedule() throws Exception {
        Fixture f = fixture("Home");
        putSettings(f.admin(), f.group(), settingsJson("Home", "THURSDAY", "20:00", "Asia/Tbilisi"))
                .andExpect(status().isOk());
        CreatedInvite invite = createInvite(f.admin(), f.group());
        TestUser joiner = newUser("Joiner");

        join(joiner, invite.code()).andExpect(status().isOk())
                .andExpect(content().json(
                        groupJson(f.group(), "Home", Role.MEMBER, "THURSDAY", "20:00", "Asia/Tbilisi"),
                        JsonCompareMode.STRICT));
    }

    /** BR-02: a MEMBER reads the schedule, and cannot change it (403, nothing written); the ADMIN can. */
    @Test
    void br02_memberReadsSchedule_cannotChangeIt_403_adminCan() throws Exception {
        Fixture f = fixture("Home");
        TestUser member = newUser("Member");
        addMember(f.group(), member, Role.MEMBER, DEFAULT_NOW.plusSeconds(60));
        Map<String, Object> before = groupRow(f.group());
        String body = settingsJson("Home", "SUNDAY", "10:00", "Asia/Jerusalem");

        getGroup(member, f.group()).andExpect(status().isOk())
                .andExpect(content().json(groupJson(f.group(), "Home", Role.MEMBER, "SATURDAY", "22:00",
                        "Asia/Jerusalem"), JsonCompareMode.STRICT));
        putSettings(member, f.group(), body)
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(FORBIDDEN, JsonCompareMode.STRICT));
        assertThat(groupRow(f.group())).isEqualTo(before);

        putSettings(f.admin(), f.group(), body).andExpect(status().isOk());
        getGroup(member, f.group()).andExpect(status().isOk())
                .andExpect(content().json(groupJson(f.group(), "Home", Role.MEMBER, "SUNDAY", "10:00",
                        "Asia/Jerusalem"), JsonCompareMode.STRICT));
    }

    /** Any ADMIN, not only the creator, may change the settings; the response role is ADMIN. */
    @Test
    void adr007_secondAdmin_200_roleAdmin() throws Exception {
        Fixture f = fixture("Home");
        TestUser second = newUser("Second");
        addMember(f.group(), second, Role.ADMIN, Instant.parse("2026-12-08T10:01:00Z"));

        putSettings(second, f.group(), defaultsJson("Shared")).andExpect(status().isOk())
                .andExpect(content().json(groupJson(f.group(), "Shared", Role.ADMIN, "SATURDAY", "22:00",
                        "Asia/Jerusalem"), JsonCompareMode.STRICT));
    }
}
