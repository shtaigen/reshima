package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * The weekly close job (ADR-011 "Close job"; FR-20, LS-02, BR-10, BR-11): run directly with {@code CLOCK}.
 * The database is shared with other test classes, so a run also closes their due lists; every assertion is
 * about this test's own groups.
 */
@ExtendWith(OutputCaptureExtension.class)
class WeeklyCloseJobTest extends ListApiTest {

    /** {@code closes_at} of a group created at {@code DEFAULT_NOW}: Saturday 2026-12-12 22:00 Jerusalem (UTC+2). */
    static final Instant FIRST_CLOSE = Instant.parse("2026-12-12T20:00:00Z");
    /** The next Saturday 22:00 Jerusalem after {@link #FIRST_CLOSE}. */
    static final Instant SECOND_CLOSE = Instant.parse("2026-12-19T20:00:00Z");

    static final ZoneId JERUSALEM = ZoneId.of("Asia/Jerusalem");

    long listCount(long groupId) {
        return count("select count(*) from week_lists where group_id = ?", groupId);
    }

    @Test
    void fr20_ls02_atClosesAt_archivesAndStartsEmptyList() throws Exception {
        Owner o = owner("Mom");
        addedItem(o, "Milk");
        long bread = addedItem(o, "Bread");
        setStatus(o, bread, statusJson("BOUGHT")).andExpect(status().isOk());
        long revision = revision(o.list());
        List<Map<String, Object>> itemsBefore = itemRows(o.list());
        assertThat(closesAt(o.list())).isEqualTo(FIRST_CLOSE);

        runCloseAt(FIRST_CLOSE);

        assertThat(listStatus(o.list())).isEqualTo("ARCHIVED");
        assertThat(instant("select closed_at from week_lists where id = ?", o.list())).isEqualTo(FIRST_CLOSE);
        assertThat(revision(o.list())).isEqualTo(revision).isEqualTo(3);
        assertThat(itemRows(o.list())).isEqualTo(itemsBefore).hasSize(2); // BR-11: NEEDED included

        long next = activeListId(o.group());
        assertThat(next).isNotEqualTo(o.list());
        assertThat(listCount(o.group())).isEqualTo(2);
        assertThat(instant("select started_at from week_lists where id = ?", next)).isEqualTo(FIRST_CLOSE);
        assertThat(closesAt(next)).isEqualTo(SECOND_CLOSE);
        assertThat(revision(next)).isZero();
        assertThat(itemCount(next)).isZero();
    }

    @Test
    void adr011_oneMicrosecondBefore_nothingWritten() throws Exception {
        Owner o = owner("Mom");
        addedItem(o, "Milk");
        List<?> before = state(o.group());
        String xmin = xmin("week_lists", o.list());

        runCloseAt(FIRST_CLOSE.minus(1, ChronoUnit.MICROS));

        assertThat(state(o.group())).isEqualTo(before);
        assertThat(xmin("week_lists", o.list())).isEqualTo(xmin);
        assertThat(listStatus(o.list())).isEqualTo("ACTIVE");
    }

    @Test
    void adr011_secondRunSameNow_nothingWritten() throws Exception {
        Owner o = owner("Mom");
        runCloseAt(FIRST_CLOSE);
        long next = activeListId(o.group());
        String oldXmin = xmin("week_lists", o.list());
        String nextXmin = xmin("week_lists", next);
        List<?> before = state(o.group());

        closeJob.run();

        assertThat(xmin("week_lists", o.list())).isEqualTo(oldXmin);
        assertThat(xmin("week_lists", next)).isEqualTo(nextXmin);
        assertThat(state(o.group())).isEqualTo(before);
        assertThat(count("select count(*) from week_lists where group_id = ? and status = 'ACTIVE'", o.group()))
                .isEqualTo(1);
    }

    /** The server was down for three weeks: one archive, one new list for the next moment after now; no empty weeks. */
    @Test
    void adr011_missedCloses_threeWeeksLate_oneArchiveOneNewList() throws Exception {
        Owner o = owner("Mom");
        Instant now = FIRST_CLOSE.plus(Duration.ofDays(21)).plus(Duration.ofHours(3)); // Sunday 2027-01-03 01:00 local

        runCloseAt(now);

        assertThat(listStatus(o.list())).isEqualTo("ARCHIVED");
        assertThat(instant("select closed_at from week_lists where id = ?", o.list())).isEqualTo(now);
        assertThat(listCount(o.group())).isEqualTo(2);
        long next = activeListId(o.group());
        assertThat(instant("select started_at from week_lists where id = ?", next)).isEqualTo(now);
        assertThat(closesAt(next)).isEqualTo(Instant.parse("2027-01-09T20:00:00Z"));
    }

    /** BR-10: the new {@code closes_at} follows the schedule stored on the group row, not the default. */
    @Test
    void br10_scheduleFromGroupRow_nonDefault() throws Exception {
        Owner o = owner("Mom");
        jdbc.update("""
                update groups set close_day_of_week = 'MONDAY', close_local_time = '07:30',
                    time_zone = 'America/New_York'
                where id = ?
                """, o.group());

        runCloseAt(FIRST_CLOSE); // Saturday 15:00 in New York (UTC-5)

        long next = activeListId(o.group());
        assertThat(next).isNotEqualTo(o.list());
        assertThat(closesAt(next)).isEqualTo(Instant.parse("2026-12-14T12:30:00Z")); // Monday 07:30 EST
    }

    /**
     * BR-10 across daylight saving in {@code Asia/Jerusalem}: the transitions come from the zone rules. The
     * list's {@code closes_at} is set to the last Saturday 22:00 before the transition; the new one is the next
     * Saturday 22:00 local, which is not 7 × 24 h later.
     */
    @Test
    void br10_scheduleAcrossDaylightSaving_jerusalem() throws Exception {
        ZoneRules rules = JERUSALEM.getRules();
        ZoneOffsetTransition spring = rules.nextTransition(Instant.parse("2027-01-01T00:00:00Z"));
        ZoneOffsetTransition autumn = rules.nextTransition(spring.getInstant());
        assertThat(spring.isGap()).isTrue();
        assertThat(autumn.isOverlap()).isTrue();

        for (ZoneOffsetTransition transition : new ZoneOffsetTransition[] {spring, autumn}) {
            Owner o = owner("Mom");
            LocalDate saturday = transition.getDateTimeBefore().toLocalDate()
                    .with(TemporalAdjusters.previousOrSame(DayOfWeek.SATURDAY));
            if (!local(saturday).isBefore(transition.getInstant())) {
                saturday = saturday.minusWeeks(1);
            }
            Instant closeAt = local(saturday);
            jdbc.update("update week_lists set closes_at = ? where id = ?", Timestamp.from(closeAt), o.list());

            runCloseAt(closeAt);

            Instant next = closesAt(activeListId(o.group()));
            assertThat(next).isAfter(transition.getInstant());
            ZonedDateTime local = next.atZone(JERUSALEM);
            assertThat(local.toLocalDate()).isEqualTo(saturday.plusWeeks(1));
            assertThat(local.toLocalTime()).isEqualTo(LocalTime.of(22, 0));
            Duration change = Duration.ofSeconds(transition.getOffsetAfter().getTotalSeconds()
                    - transition.getOffsetBefore().getTotalSeconds());
            assertThat(Duration.between(closeAt, next))
                    .isEqualTo(Duration.ofDays(7).minus(change))
                    .isNotEqualTo(Duration.ofDays(7));
        }
    }

    @Test
    void adr011_severalGroups_twoDueClosed_notDueUntouched() throws Exception {
        Owner a = owner("Anna");
        Owner b = owner("Boris");
        Owner c = owner("Carmel");
        jdbc.update("update week_lists set closes_at = ? where id = ?",
                Timestamp.from(FIRST_CLOSE.plus(1, ChronoUnit.MICROS)), c.list());
        String cXmin = xmin("week_lists", c.list());

        runCloseAt(FIRST_CLOSE);

        assertThat(listStatus(a.list())).isEqualTo("ARCHIVED");
        assertThat(listStatus(b.list())).isEqualTo("ARCHIVED");
        assertThat(listCount(a.group())).isEqualTo(2);
        assertThat(listCount(b.group())).isEqualTo(2);
        assertThat(listStatus(c.list())).isEqualTo("ACTIVE");
        assertThat(xmin("week_lists", c.list())).isEqualTo(cXmin);
        assertThat(listCount(c.group())).isEqualTo(1);
    }

    /**
     * A group whose close fails (a time zone that {@code ZoneId.of} rejects, set in SQL; it is first in the run's
     * order) rolls back alone and is logged at ERROR with its id and the stack trace; the other due group is
     * still closed. The broken group is deleted afterwards, so later runs do not log it again.
     */
    @Test
    void adr011_oneGroupFails_loggedAtErrorWithId_otherDueGroupClosed(CapturedOutput output) throws Exception {
        Owner bad = owner("Bad");
        Owner good = owner("Good");
        try {
            jdbc.update("update groups set time_zone = 'Not/AZone' where id = ?", bad.group());
            jdbc.update("update week_lists set closes_at = ? where id = ?",
                    Timestamp.from(FIRST_CLOSE.minusSeconds(60)), bad.list());
            String badXmin = xmin("week_lists", bad.list());

            runCloseAt(FIRST_CLOSE);

            assertThat(listStatus(bad.list())).isEqualTo("ACTIVE");
            assertThat(xmin("week_lists", bad.list())).isEqualTo(badXmin);
            assertThat(listCount(bad.group())).isEqualTo(1);
            assertThat(Pattern.compile("ERROR.*Weekly close failed for group " + bad.group() + "\\R")
                    .matcher(output.getAll()).find()).isTrue();
            assertThat(output.getAll()).contains("java.time.zone.ZoneRulesException");

            assertThat(listStatus(good.list())).isEqualTo("ARCHIVED");
            assertThat(listCount(good.group())).isEqualTo(2);
        } finally {
            jdbc.update("delete from groups where id = ?", bad.group());
        }
    }

    private static Instant local(LocalDate saturday) {
        return ZonedDateTime.of(saturday, LocalTime.of(22, 0), JERUSALEM).toInstant();
    }
}
