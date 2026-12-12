package io.github.shtaigen.reshima.group;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MvcResult;

/** {@code POST /api/groups}: FR-04, LS-01, BR-10, BR-16 (ADR-007). */
class CreateGroupTest extends GroupApiTest {

    static final ZoneId JERUSALEM = ZoneId.of("Asia/Jerusalem");

    @Test
    void fr04_create_201_locationAndBody_groupMembershipAndActiveList() throws Exception {
        TestUser user = newUser("Alice");

        MvcResult result = createGroupRequest(user, json(Map.of("name", "Family"))).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        long id = ((Number) JsonPath.read(body(result), "$.id")).longValue();
        assertThat(result.getResponse().getHeader("Location")).isEqualTo("/api/groups/" + id);
        assertThat(MediaType.parseMediaType(result.getResponse().getContentType())).isEqualTo(MediaType.APPLICATION_JSON);
        org.skyscreamer.jsonassert.JSONAssert.assertEquals(
                "{\"id\":" + id + ",\"name\":\"Family\",\"role\":\"ADMIN\"," + DEFAULT_SCHEDULE_JSON + "}",
                body(result), true);

        Map<String, Object> group = jdbc.queryForMap(
                "select name, close_day_of_week, close_local_time::text as t, time_zone, version from groups where id = ?", id);
        assertThat(group).containsEntry("name", "Family").containsEntry("close_day_of_week", "SATURDAY")
                .containsEntry("t", "22:00:00").containsEntry("time_zone", "Asia/Jerusalem").containsEntry("version", 0L);
        assertThat(instant("select created_at from groups where id = ?", id)).isEqualTo(DEFAULT_NOW);

        assertThat(count("select count(*) from memberships where group_id = ?", id)).isEqualTo(1);
        assertThat(roleOf(id, user)).isEqualTo("ADMIN");
        assertThat(instant("select joined_at from memberships where group_id = ?", id)).isEqualTo(DEFAULT_NOW);

        assertThat(count("select count(*) from week_lists where group_id = ?", id)).isEqualTo(1);
        Map<String, Object> list = jdbc.queryForMap(
                "select status, closed_at, revision from week_lists where group_id = ?", id);
        assertThat(list).containsEntry("status", "ACTIVE").containsEntry("revision", 0L);
        assertThat(list.get("closed_at")).isNull();
        assertThat(instant("select started_at from week_lists where group_id = ?", id)).isEqualTo(DEFAULT_NOW);
        // DEFAULT_NOW is Tuesday 2026-12-08; the next close is Saturday 2026-12-12 22:00 in Asia/Jerusalem.
        LocalDate saturday = LocalDate.of(2026, 12, 12);
        assertThat(saturday.getDayOfWeek()).isEqualTo(DayOfWeek.SATURDAY);
        assertThat(instant("select closes_at from week_lists where group_id = ?", id))
                .isEqualTo(ZonedDateTime.of(saturday, LocalTime.of(22, 0), JERUSALEM).toInstant());
    }

    /** ADR-005 "Wrong JSON types": a number or boolean for the name is 400, not the name "123". */
    @Test
    void adr005_numericOrBooleanName_400WithoutErrors_nothingCreated_stringNameSucceeds() throws Exception {
        TestUser user = newUser("Alice");
        String countAll = "select (select count(*) from groups) + (select count(*) from memberships)"
                + " + (select count(*) from week_lists)";
        int before = count(countAll);

        for (String bad : new String[] {"{\"name\":123}", "{\"name\":true}", "{\"name\":1.5}"}) {
            createGroupRequest(user, bad)
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(content().json(BAD_REQUEST, JsonCompareMode.STRICT));
        }
        assertThat(count(countAll)).isEqualTo(before);
        assertThat(count("select count(*) from memberships where user_id = ?", user.id())).isZero();

        createGroupRequest(user, "{\"name\":\"123\"}").andExpect(status().isCreated())
                .andExpect(content().json("{\"name\":\"123\",\"role\":\"ADMIN\"}", JsonCompareMode.LENIENT));
    }

    @Test
    void br10_createdExactlyAtTheClose_firstListClosesNextWeek_timesFromTheClock() throws Exception {
        Instant atClose = ZonedDateTime.of(LocalDate.of(2026, 12, 12), LocalTime.of(22, 0), JERUSALEM).toInstant();
        CLOCK.set(atClose.plusNanos(123_456_789));
        long id = createGroup(newUser("Bob"), "Week");

        Instant truncated = atClose.plusNanos(123_456_000);
        assertThat(instant("select created_at from groups where id = ?", id)).isEqualTo(truncated);
        assertThat(instant("select started_at from week_lists where group_id = ?", id)).isEqualTo(truncated);
        assertThat(instant("select closes_at from week_lists where group_id = ?", id))
                .isEqualTo(ZonedDateTime.of(LocalDate.of(2026, 12, 19), LocalTime.of(22, 0), JERUSALEM).toInstant());
    }

    @Test
    void br16_empty_400_mustNotBeBlank() throws Exception {
        assertRejected("{\"name\":\"\"}", GroupName.BLANK, "{\"name\":\"a\"}");
    }

    @Test
    void br16_spacesOnly_400_mustNotBeBlank() throws Exception {
        assertRejected("{\"name\":\"  \\t \"}", GroupName.BLANK, "{\"name\":\"  a \"}");
    }

    @Test
    void br16_missing_400_mustNotBeBlank() throws Exception {
        assertRejected("{}", GroupName.BLANK, "{\"name\":\"a\"}");
    }

    @Test
    void br16_null_400_mustNotBeBlank() throws Exception {
        assertRejected("{\"name\":null}", GroupName.BLANK, "{\"name\":\"a\"}");
    }

    @Test
    void br16_51CodePointsAfterStrip_400_tooLong() throws Exception {
        assertRejected(json(Map.of("name", " " + "a".repeat(51) + " ")), GroupName.TOO_LONG,
                json(Map.of("name", " " + "a".repeat(50) + " ")));
    }

    @Test
    void br16_nul_400() throws Exception {
        assertRejected(json(Map.of("name", "Fam\0ily")), GroupName.NUL, json(Map.of("name", "Family")));
    }

    @Test
    void br16_tooLongAndNul_400_oneErrorInOrder() throws Exception {
        assertRejected(json(Map.of("name", "a".repeat(50) + "\0")), GroupName.TOO_LONG,
                json(Map.of("name", "a".repeat(50))));
    }

    @Test
    void br16_50CodePointsWithSurroundingSpaces_201_storedStripped() throws Exception {
        String name = "b".repeat(50);
        long id = createGroup(newUser("Carol"), "  " + name + "\t ");
        assertThat(jdbc.queryForObject("select name from groups where id = ?", String.class, id)).isEqualTo(name);
    }

    @Test
    void br16_50Emoji_100Utf16Units_201() throws Exception {
        String name = "😀".repeat(50);
        assertThat(name.length()).isEqualTo(100);
        TestUser user = newUser("Dan");
        createGroupRequest(user, json(Map.of("name", name)))
                .andExpect(status().isCreated())
                .andExpect(content().json("{\"name\":\"" + name + "\",\"role\":\"ADMIN\"}", JsonCompareMode.LENIENT));
        assertThat(jdbc.queryForObject("select name from groups g join memberships m on m.group_id = g.id where m.user_id = ?",
                String.class, user.id())).isEqualTo(name);
    }

    /** 400 with one {@code errors} entry, no group for the user; then the body with only that cause removed → 201. */
    private void assertRejected(String badBody, String message, String fixedBody) throws Exception {
        TestUser user = newUser("Rejected");
        int groupsBefore = count("select count(*) from groups");

        createGroupRequest(user, badBody)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json("""
                        {"title":"Bad Request","status":400,"detail":"The request is invalid.",
                         "errors":[{"field":"name","message":"%s"}]}""".formatted(message), JsonCompareMode.STRICT));

        assertThat(count("select count(*) from memberships where user_id = ?", user.id())).isZero();
        assertThat(count("select count(*) from groups")).isEqualTo(groupsBefore);

        createGroupRequest(user, fixedBody).andExpect(status().isCreated());
        assertThat(count("select count(*) from memberships where user_id = ?", user.id())).isEqualTo(1);
    }
}
