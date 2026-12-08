package com.system.reportjob.infrastructure.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.TimeZone;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.system.reportjob.domain.model.TriggerDefinition.CalendarInterval;
import com.system.reportjob.domain.model.TriggerDefinition.Cron;
import com.system.reportjob.domain.model.TriggerDefinition.DailyTimeInterval;
import com.system.reportjob.domain.model.TriggerDefinition.Simple;

/** Preview không chạm scheduler nên không cần Spring/Docker. */
class QuartzSchedulerGatewayAdapterPreviewTest {

    private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z"); // thứ Hai
    private static final TimeZone ORIGINAL_DEFAULT = TimeZone.getDefault();

    private final QuartzSchedulerGatewayAdapter gateway =
            new QuartzSchedulerGatewayAdapter(null, new QuartzTriggerFactory(Clock.fixed(NOW, ZoneOffset.UTC)));

    @AfterEach
    void restoreJvmTimezone() {
        TimeZone.setDefault(ORIGINAL_DEFAULT);
    }

    @Test
    void previewCronInVietnamTime() {
        assertThat(gateway.previewFireTimes(new Cron("0 0 8 ? * MON"), "Asia/Ho_Chi_Minh", 5))
                .containsExactly(
                        Instant.parse("2026-12-07T01:00:00Z"),
                        Instant.parse("2026-12-14T01:00:00Z"),
                        Instant.parse("2026-12-21T01:00:00Z"),
                        Instant.parse("2026-12-28T01:00:00Z"),
                        Instant.parse("2027-01-04T01:00:00Z"));
    }

    @Test
    void previewSimpleRepeatsEveryInterval() {
        assertThat(gateway.previewFireTimes(new Simple(600, -1), null, 3))
                .containsExactly(
                        Instant.parse("2026-12-07T00:00:00Z"),
                        Instant.parse("2026-12-07T00:10:00Z"),
                        Instant.parse("2026-12-07T00:20:00Z"));
    }

    @Test
    void previewDailyIntervalFollowsJvmDefaultZone() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Ho_Chi_Minh"));

        assertThat(gateway.previewFireTimes(
                        new DailyTimeInterval(LocalTime.of(8, 0), LocalTime.of(9, 0), 30), "Asia/Ho_Chi_Minh", 4))
                .containsExactly(
                        Instant.parse("2026-12-07T01:00:00Z"),
                        Instant.parse("2026-12-07T01:30:00Z"),
                        Instant.parse("2026-12-07T02:00:00Z"),
                        Instant.parse("2026-12-08T01:00:00Z"));
    }

    @Test
    void previewSimplePastStartAtStartsFromNextAlignedInstant() {
        assertThat(gateway.previewFireTimes(new Simple(600, -1, LocalDateTime.of(2026, 12, 6, 23, 45)), "UTC", 2))
                .containsExactly(Instant.parse("2026-12-07T00:05:00Z"), Instant.parse("2026-12-07T00:15:00Z"));
    }

    @Test
    void previewCalendarIntervalPastStartAtStartsFromNextRunAtSameTimeOfDay() {
        assertThat(gateway.previewFireTimes(
                        new CalendarInterval(1, LocalDateTime.of(2026, 11, 20, 8, 0)), "Asia/Ho_Chi_Minh", 2))
                .containsExactly(Instant.parse("2026-12-07T01:00:00Z"), Instant.parse("2026-12-08T01:00:00Z"));
    }

    @Test
    void previewOfFiniteSimpleWithNoRunsLeftIsEmpty() {
        assertThat(gateway.previewFireTimes(new Simple(600, 1, LocalDateTime.of(2026, 12, 6, 23, 45)), "UTC", 3))
                .isEmpty();
    }

    @Test
    void previewOfCronInPastYearIsEmpty() {
        assertThat(gateway.previewFireTimes(new Cron("0 0 8 1 1 ? 2020"), "UTC", 3))
                .isEmpty();
    }

    @Test
    void previewRejectsUnknownTimezone() {
        assertThatThrownBy(() -> gateway.previewFireTimes(new Cron("0 0 8 ? * MON"), "GMT+7 Ha Noi", 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("timezoneId");
    }
}
