package io.github.shtaigen.reshima.group;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;

/**
 * Field checks of {@code PUT /api/groups/{groupId}} (ADR-007 "Group settings"; BR-10, BR-16, ADR-005): every
 * 400 with its full body and the group row unchanged ({@code xmin} and every column), then the same request
 * without that one cause → 200.
 */
class GroupSettingsValidationTest extends GroupApiTest {

    static final String VALID_NAME = "Home";

    static String invalid(String field, String message) {
        return """
                {"title":"Bad Request","status":400,"detail":"The request is invalid.",\
                "errors":[{"field":"%s","message":"%s"}]}""".formatted(field, message);
    }

    /** An ADMIN's own group with the defaults. */
    record Fixture(long group, TestUser admin) {
    }

    Fixture fixture() throws Exception {
        TestUser admin = newUser("Admin");
        return new Fixture(createGroup(admin, VALID_NAME), admin);
    }

    /** 400 with exactly {@code expectedBody}, nothing written; then {@code fixedBody} → 200. */
    private void assertRejected(String badBody, String expectedBody, String fixedBody) throws Exception {
        Fixture f = fixture();
        Map<String, Object> before = groupRow(f.group());

        putSettings(f.admin(), f.group(), badBody)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().json(expectedBody, JsonCompareMode.STRICT));
        assertThat(groupRow(f.group())).isEqualTo(before);

        putSettings(f.admin(), f.group(), fixedBody).andExpect(status().isOk());
    }

    private static Map<String, Object> valid() {
        return settings("Other", "SUNDAY", "08:00", "Europe/Moscow");
    }

    private static String with(String field, Object value) {
        Map<String, Object> body = valid();
        body.put(field, value);
        return json(body);
    }

    private static String without(String field) {
        Map<String, Object> body = valid();
        body.remove(field);
        return json(body);
    }

    // --- name (BR-16) ---

    @Test
    void br16_blank_400() throws Exception {
        assertRejected(with("name", " \t "), invalid("name", GroupName.BLANK), with("name", " a "));
    }

    @Test
    void br16_missingAndNull_400_blank() throws Exception {
        assertRejected(without("name"), invalid("name", GroupName.BLANK), json(valid()));
        assertRejected(with("name", null), invalid("name", GroupName.BLANK), json(valid()));
    }

    @Test
    void br16_51CodePoints_400() throws Exception {
        assertRejected(with("name", "a".repeat(51)), invalid("name", GroupName.TOO_LONG), with("name", "a".repeat(50)));
    }

    @Test
    void br16_nul_400() throws Exception {
        assertRejected(with("name", "Ho\0me"), invalid("name", GroupName.NUL), with("name", "Home"));
    }

    // --- closeLocalTime ---

    @ParameterizedTest
    @ValueSource(strings = {"22:00:00", "7:00", "24:00", "22:60", ""})
    void adr007_time_invalid_400(String time) throws Exception {
        assertRejected(with("closeLocalTime", time), invalid("closeLocalTime", ScheduleInput.TIME_FORMAT),
                with("closeLocalTime", "22:00"));
    }

    @Test
    void adr007_time_missingAndNull_400() throws Exception {
        assertRejected(without("closeLocalTime"), invalid("closeLocalTime", ScheduleInput.TIME_FORMAT), json(valid()));
        assertRejected(with("closeLocalTime", null), invalid("closeLocalTime", ScheduleInput.TIME_FORMAT),
                json(valid()));
    }

    // --- timeZone ---

    @ParameterizedTest
    @ValueSource(strings = {"+02:00", "Z", "UTC+2", "GMT+02:00", "asia/jerusalem", "Not/AZone", ""})
    void adr007_zone_invalid_400(String zone) throws Exception {
        assertRejected(with("timeZone", zone), invalid("timeZone", ScheduleInput.UNKNOWN_ZONE),
                with("timeZone", "Asia/Jerusalem"));
    }

    @Test
    void adr007_zone_missingAndNull_400() throws Exception {
        assertRejected(without("timeZone"), invalid("timeZone", ScheduleInput.UNKNOWN_ZONE), json(valid()));
        assertRejected(with("timeZone", null), invalid("timeZone", ScheduleInput.UNKNOWN_ZONE), json(valid()));
    }

    /** Ids of the available set, also the non-region ones ADR-007 names, are stored exactly. */
    @ParameterizedTest
    @ValueSource(strings = {"UTC", "Etc/GMT-2", "America/New_York"})
    void adr007_zone_availableIds_200_storedExactly(String zone) throws Exception {
        Fixture f = fixture();
        putSettings(f.admin(), f.group(), with("timeZone", zone)).andExpect(status().isOk())
                .andExpect(content().json(groupJson(f.group(), "Other", Role.ADMIN, "SUNDAY", "08:00", zone),
                        JsonCompareMode.STRICT));
        assertThat(groupRow(f.group())).containsEntry("time_zone", zone);
    }

    // --- order of fields: name, closeLocalTime, timeZone ---

    /**
     * Two causes: only the first in the field order is reported; without it the second is reported; without
     * both → 200 (via {@link #assertRejected}).
     */
    private void assertOrder(String field1, Object bad1, String message1, String field2, Object bad2,
                             String message2) throws Exception {
        Map<String, Object> both = valid();
        both.put(field1, bad1);
        both.put(field2, bad2);
        assertRejected(json(both), invalid(field1, message1), json(valid()));
        assertRejected(with(field2, bad2), invalid(field2, message2), json(valid()));
    }

    @Test
    void adr007_order_nameBeforeTime() throws Exception {
        assertOrder("name", "", GroupName.BLANK, "closeLocalTime", "25:00", ScheduleInput.TIME_FORMAT);
    }

    @Test
    void adr007_order_timeBeforeZone() throws Exception {
        assertOrder("closeLocalTime", "7:00", ScheduleInput.TIME_FORMAT, "timeZone", "+02:00",
                ScheduleInput.UNKNOWN_ZONE);
    }

    @Test
    void adr007_order_nameBeforeZone() throws Exception {
        assertOrder("name", null, GroupName.BLANK, "timeZone", "Not/AZone", ScheduleInput.UNKNOWN_ZONE);
    }

    // --- 400 without errors (ADR-005) ---

    @Test
    void adr007_dayMissingNullUnknownOrNumber_400WithoutErrors() throws Exception {
        for (String bad : new String[] {without("closeDayOfWeek"), with("closeDayOfWeek", null),
                with("closeDayOfWeek", "saturday"), with("closeDayOfWeek", "6"), with("closeDayOfWeek", 6)}) {
            assertRejected(bad, BAD_REQUEST, json(valid()));
        }
    }

    @Test
    void adr005_numberOrBooleanForTimeOrZone_400WithoutErrors() throws Exception {
        for (String bad : new String[] {with("closeLocalTime", 2200), with("closeLocalTime", true),
                with("timeZone", 2), with("timeZone", false)}) {
            assertRejected(bad, BAD_REQUEST, json(valid()));
        }
    }

    /** Jackson and the day check come before the field checks: a null day with a blank name → no {@code errors}. */
    @Test
    void adr007_order_nullDayBeforeFieldChecks() throws Exception {
        Map<String, Object> body = valid();
        body.put("closeDayOfWeek", null);
        body.put("name", "");
        assertRejected(json(body), BAD_REQUEST, json(valid()));
        assertRejected(with("name", ""), invalid("name", GroupName.BLANK), json(valid()));
    }

    /** ADR-005 (step 1g-4 plan review, Q1): an enum name with surrounding whitespace is read as the constant. */
    @Test
    void adr005_dayWithSurroundingWhitespace_200_storedAsConstant() throws Exception {
        Fixture f = fixture();
        putSettings(f.admin(), f.group(), with("closeDayOfWeek", " SATURDAY ")).andExpect(status().isOk());
        assertThat(groupRow(f.group())).containsEntry("close_day_of_week", "SATURDAY");
    }

    @Test
    void adr005_nonNumericGroupId_400() throws Exception {
        TestUser user = newUser("Admin");
        mvc.perform(bearer(put("/api/groups/abc"), user.token())
                        .contentType(MediaType.APPLICATION_JSON).content(json(valid())))
                .andExpect(status().isBadRequest())
                .andExpect(content().json(BAD_REQUEST, JsonCompareMode.STRICT));
    }

    @Test
    void adr005_noToken_401_nothingWritten() throws Exception {
        Fixture f = fixture();
        Map<String, Object> before = groupRow(f.group());

        mvc.perform(put("/api/groups/" + f.group()).contentType(MediaType.APPLICATION_JSON).content(json(valid())))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(content().json("""
                        {"title":"Unauthorized","status":401,"detail":"Authentication is required."}""",
                        JsonCompareMode.STRICT));

        assertThat(groupRow(f.group())).isEqualTo(before);
        putSettings(f.admin(), f.group(), json(valid())).andExpect(status().isOk());
    }
}
