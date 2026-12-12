package io.github.shtaigen.reshima.group;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** BR-10, ADR-007 "Group settings": the time and zone checks of the settings {@code PUT}, as plain unit tests. */
class ScheduleInputTest {

    @Test
    void br10_time_HHmm_accepted_secondsZero() {
        assertThat(ScheduleInput.closeTime("00:00")).contains(LocalTime.MIDNIGHT);
        assertThat(ScheduleInput.closeTime("23:59")).contains(LocalTime.of(23, 59));
        assertThat(ScheduleInput.closeTime("07:05")).contains(LocalTime.of(7, 5, 0, 0));
        assertThat(ScheduleInput.closeTime("19:30")).contains(LocalTime.of(19, 30));
    }

    /**
     * Seconds, one digit, out of range, blanks, a trailing line break (the {@code $} trap: the whole string must
     * match), non-ASCII digits ({@code Integer.parseInt} would accept them), a fraction.
     */
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"22:00:00", "7:00", "24:00", "22:60", " 22:00", "22:00 ", "22:00\n", "٢٢:٠٠",
            "22:0", "2200", "22-00", "22:00.0", "T22:00", " "})
    void br10_time_otherwise_rejected(String raw) {
        assertThat(ScheduleInput.closeTime(raw)).isEmpty();
    }

    @Test
    void adr007_format_HHmm_notToString() {
        assertThat(ScheduleInput.format(LocalTime.of(7, 5))).isEqualTo("07:05");
        assertThat(ScheduleInput.format(LocalTime.MIDNIGHT)).isEqualTo("00:00");
        assertThat(ScheduleInput.format(LocalTime.of(22, 0, 30))).isEqualTo("22:00");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Asia/Jerusalem", "America/New_York", "UTC", "Etc/GMT-2", "Europe/Moscow"})
    void br10_zone_availableIds_accepted(String zone) {
        assertThat(ScheduleInput.isAvailableZone(zone)).isTrue();
    }

    /** Fixed offsets that only {@code ZoneId.of} accepts, wrong case, unknown, blank, null. */
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            "+02:00", "Z", "UTC+2", "GMT+02:00", "asia/jerusalem", "Not/AZone", " Asia/Jerusalem", "EST"})
    void br10_zone_otherwise_rejected(String zone) {
        assertThat(ScheduleInput.isAvailableZone(zone)).isFalse();
    }

    @Test
    void adr003_everyAvailableId_fitsVarchar64_andTheSetIsTheJdks() {
        assertThat(ScheduleInput.AVAILABLE_ZONES).isEqualTo(ZoneId.getAvailableZoneIds());
        assertThat(ScheduleInput.AVAILABLE_ZONES)
                .allSatisfy(id -> assertThat(id.codePointCount(0, id.length())).isLessThanOrEqualTo(64));
    }

    @Test
    void adr007_texts() {
        assertThat(ScheduleInput.TIME_FORMAT).isEqualTo("must be a time in HH:mm format");
        assertThat(ScheduleInput.UNKNOWN_ZONE).isEqualTo("must be a known time zone");
        assertThat(ScheduleInput.TIME_PATTERN).isEqualTo("^([01][0-9]|2[0-3]):[0-5][0-9]$");
    }
}
