package io.github.shtaigen.reshima.group;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.time.zone.ZoneOffsetTransition;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MvcResult;

/**
 * BR-10, ADR-010, ADR-011, LS-02: a changed schedule applies to the next list only. The ACTIVE list keeps its
 * body, {@code revision} and ETag; the real close job at the old {@code closes_at} creates the next list from
 * the new schedule, also across a daylight saving change of a zone other than {@code Asia/Jerusalem}.
 */
class GroupSettingsNextListTest extends GroupApiTest {

    static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

    MvcResult getActive(TestUser user, long groupId, String ifNoneMatch) throws Exception {
        var request = bearer(get("/api/groups/" + groupId + "/lists/active"), user.token());
        if (ifNoneMatch != null) {
            request.header(HttpHeaders.IF_NONE_MATCH, ifNoneMatch);
        }
        return mvc.perform(request).andReturn();
    }

    @Test
    void br10_adr010_activeListUntouched_bodyRevisionAndETag_304WithOldETag() throws Exception {
        TestUser admin = newUser("Admin");
        long group = createGroup(admin, "Home");
        long list = activeListId(group);
        MvcResult first = getActive(admin, group, null);
        assertThat(first.getResponse().getStatus()).isEqualTo(200);
        String etag = first.getResponse().getHeader("ETag");
        String bodyBefore = body(first);
        Map<String, Object> rowBefore = listRow(list);

        putSettings(admin, group, settingsJson("Renamed", "SUNDAY", "09:15", "America/New_York"))
                .andExpect(status().isOk());

        assertThat(listRow(list)).isEqualTo(rowBefore);
        MvcResult poll = getActive(admin, group, etag);
        assertThat(poll.getResponse().getStatus()).isEqualTo(304);
        assertThat(poll.getResponse().getHeader("ETag")).isEqualTo(etag);
        MvcResult again = getActive(admin, group, null);
        assertThat(body(again)).isEqualTo(bodyBefore);
        assertThat(again.getResponse().getHeader("ETag")).isEqualTo(etag);
    }

    /**
     * The close at the old {@code closes_at} (Saturday 22:00 Jerusalem) creates the next list from the new
     * schedule (Sunday 09:15 New York). Then, across New York's next daylight saving change (taken from the zone
     * rules): a run at the last Sunday 09:15 before it (a missed close, ADR-011) creates a list whose
     * {@code closes_at} is the next Sunday 09:15 local, which is not 7 × 24 h later.
     */
    @Test
    void br10_adr011_nextListFromNewSchedule_thenAcrossNewYorkDaylightSaving() throws Exception {
        TestUser admin = newUser("Admin");
        long group = createGroup(admin, "Home");
        long first = activeListId(group);
        assertThat(closesAt(first)).isEqualTo(FIRST_CLOSE);
        putSettings(admin, group, settingsJson("Home", "SUNDAY", "09:15", "America/New_York"))
                .andExpect(status().isOk());

        runCloseAt(FIRST_CLOSE);

        assertThat(listStatus(first)).isEqualTo("ARCHIVED");
        long second = activeListId(group);
        Instant expected = ZonedDateTime.of(LocalDate.of(2026, 12, 13), LocalTime.of(9, 15), NEW_YORK).toInstant();
        assertThat(expected).isEqualTo(Instant.parse("2026-12-13T14:15:00Z"));
        assertThat(closesAt(second)).isEqualTo(expected);

        ZoneOffsetTransition transition = NEW_YORK.getRules().nextTransition(DEFAULT_NOW);
        assertThat(transition.isGap()).isTrue();
        LocalDate sunday = transition.getDateTimeBefore().toLocalDate()
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY));
        if (!local(sunday).isBefore(transition.getInstant())) {
            sunday = sunday.minusWeeks(1);
        }
        Instant now = local(sunday);

        runCloseAt(now);

        assertThat(listStatus(second)).isEqualTo("ARCHIVED");
        Instant next = closesAt(activeListId(group));
        assertThat(next).isAfter(transition.getInstant());
        ZonedDateTime nextLocal = next.atZone(NEW_YORK);
        assertThat(nextLocal.toLocalDate()).isEqualTo(sunday.plusWeeks(1));
        assertThat(nextLocal.toLocalTime()).isEqualTo(LocalTime.of(9, 15));
        Duration change = Duration.ofSeconds(transition.getOffsetAfter().getTotalSeconds()
                - transition.getOffsetBefore().getTotalSeconds());
        assertThat(Duration.between(now, next)).isEqualTo(Duration.ofDays(7).minus(change))
                .isNotEqualTo(Duration.ofDays(7));
    }

    private static Instant local(LocalDate sunday) {
        return ZonedDateTime.of(sunday, LocalTime.of(9, 15), NEW_YORK).toInstant();
    }
}
