package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import org.junit.jupiter.api.Test;

/** {@code closes_at}: the first schedule moment strictly after now (BR-10, ADR-011). */
class WeeklyCloseTest {

    static final ZoneId JERUSALEM = ZoneId.of("Asia/Jerusalem");
    static final LocalTime TEN_PM = LocalTime.of(22, 0);
    /** Saturday; checked in {@link #theFixedDatesAreTheExpectedWeekdays()}. */
    static final LocalDate SATURDAY = LocalDate.of(2026, 12, 12);

    @Test
    void theFixedDatesAreTheExpectedWeekdays() {
        assertThat(SATURDAY.getDayOfWeek()).isEqualTo(DayOfWeek.SATURDAY);
        assertThat(LocalDate.of(2026, 12, 8).getDayOfWeek()).isEqualTo(DayOfWeek.TUESDAY);
    }

    @Test
    void br10_beforeTheCloseInTheWeek_sameWeek() {
        Instant tuesday = local(LocalDate.of(2026, 12, 8), LocalTime.of(12, 0));
        assertThat(next(tuesday)).isEqualTo(local(SATURDAY, TEN_PM));

        Instant justBefore = local(SATURDAY, LocalTime.of(21, 59, 59));
        assertThat(next(justBefore)).isEqualTo(local(SATURDAY, TEN_PM));
    }

    @Test
    void br10_exactlyAtTheClose_nextWeek() {
        assertThat(next(local(SATURDAY, TEN_PM))).isEqualTo(local(SATURDAY.plusWeeks(1), TEN_PM));
    }

    @Test
    void br10_afterTheClose_nextWeek() {
        assertThat(next(local(SATURDAY, LocalTime.of(22, 0, 1)))).isEqualTo(local(SATURDAY.plusWeeks(1), TEN_PM));
        assertThat(next(local(SATURDAY.plusDays(1), LocalTime.of(1, 0)))).isEqualTo(local(SATURDAY.plusWeeks(1), TEN_PM));
    }

    /**
     * The next spring and autumn transitions come from the zone rules, not from memory. {@code now} is the
     * last Saturday 22:00 before the transition plus 1 s, so the transition lies between {@code now} and
     * the result.
     */
    @Test
    void br10_weekAcrossDaylightSavingChanges_still22LocalOnSaturday() {
        ZoneRules rules = JERUSALEM.getRules();
        ZoneOffsetTransition spring = rules.nextTransition(Instant.parse("2026-01-01T00:00:00Z"));
        ZoneOffsetTransition autumn = rules.nextTransition(spring.getInstant());
        assertThat(spring.isGap()).isTrue();
        assertThat(autumn.isOverlap()).isTrue();

        for (ZoneOffsetTransition transition : new ZoneOffsetTransition[] {spring, autumn}) {
            LocalDate saturday = transition.getDateTimeBefore().toLocalDate()
                    .with(TemporalAdjusters.previousOrSame(DayOfWeek.SATURDAY));
            if (!local(saturday, TEN_PM).isBefore(transition.getInstant())) {
                saturday = saturday.minusWeeks(1);
            }
            Instant now = local(saturday, TEN_PM).plusSeconds(1);

            Instant result = next(now);

            assertThat(now).isBefore(transition.getInstant());
            assertThat(transition.getInstant()).isBefore(result);
            ZonedDateTime local = result.atZone(JERUSALEM);
            assertThat(local.toLocalDate()).isEqualTo(saturday.plusWeeks(1));
            assertThat(local.getDayOfWeek()).isEqualTo(DayOfWeek.SATURDAY);
            assertThat(local.toLocalTime()).isEqualTo(TEN_PM);
            assertThat(rules.getOffset(now)).isEqualTo(transition.getOffsetBefore());
            assertThat(rules.getOffset(result)).isEqualTo(transition.getOffsetAfter());
            assertThat(transition.getOffsetAfter()).isNotEqualTo(transition.getOffsetBefore());
            // Not a fixed 7 × 24 h step: the week is longer or shorter by the offset change.
            Duration change = Duration.ofSeconds(transition.getOffsetAfter().getTotalSeconds()
                    - transition.getOffsetBefore().getTotalSeconds());
            assertThat(Duration.between(now, result))
                    .isEqualTo(Duration.ofDays(7).minusSeconds(1).minus(change))
                    .isNotEqualTo(Duration.ofDays(7).minusSeconds(1));
        }
    }

    private static Instant next(Instant now) {
        return WeeklyClose.nextClosesAt(now, DayOfWeek.SATURDAY, TEN_PM, JERUSALEM);
    }

    private static Instant local(LocalDate date, LocalTime time) {
        return ZonedDateTime.of(date, time, JERUSALEM).toInstant();
    }
}
