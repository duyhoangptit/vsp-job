package com.system.reportjob.infrastructure.scheduler;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.TimeZone;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.quartz.CalendarIntervalTrigger;
import org.quartz.CronTrigger;
import org.quartz.DailyTimeIntervalTrigger;
import org.quartz.SimpleTrigger;
import org.quartz.Trigger;
import org.quartz.TriggerUtils;
import org.quartz.spi.OperableTrigger;

import com.system.reportjob.domain.model.ScheduledTask;
import com.system.reportjob.domain.model.TriggerDefinition;
import com.system.reportjob.domain.model.TriggerDefinition.CalendarInterval;
import com.system.reportjob.domain.model.TriggerDefinition.DailyTimeInterval;
import com.system.reportjob.domain.model.TriggerDefinition.Simple;

class QuartzTriggerFactoryTest {

    private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");
    private static final TimeZone ORIGINAL_DEFAULT = TimeZone.getDefault();

    private final QuartzTriggerFactory factory = new QuartzTriggerFactory(Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void useForeignJvmTimezone() {
        TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
    }

    @AfterEach
    void restoreJvmTimezone() {
        TimeZone.setDefault(ORIGINAL_DEFAULT);
    }

    private ScheduledTask taskWith(TriggerDefinition trigger) {
        return taskWith(trigger, "UTC");
    }

    private ScheduledTask taskWith(TriggerDefinition trigger, String timezoneId) {
        return new ScheduledTask(UUID.randomUUID(), "t", "g", UUID.randomUUID(), trigger, timezoneId, 5, null);
    }

    private ScheduledTask taskWithCalendar(TriggerDefinition trigger, String calendarName) {
        return new ScheduledTask(UUID.randomUUID(), "t", "g", UUID.randomUUID(), trigger, calendarName, "UTC", 5, null);
    }

    @Test
    void buildsCronTriggerWithUtcWhenTimezoneIsNull() {
        Trigger trigger = factory.build(taskWith(new TriggerDefinition.Cron("0 0 1 * * ?"), null));

        assertThat(trigger).isInstanceOf(CronTrigger.class);
        assertThat(((CronTrigger) trigger).getTimeZone()).isEqualTo(TimeZone.getTimeZone("UTC"));
    }

    @Test
    void buildsCronTrigger() {
        Trigger trigger = factory.build(taskWith(new TriggerDefinition.Cron("0 0 1 * * ?")));

        assertThat(trigger).isInstanceOf(CronTrigger.class);
        assertThat(((CronTrigger) trigger).getCronExpression()).isEqualTo("0 0 1 * * ?");
    }

    @Test
    void buildsSimpleTrigger() {
        Trigger trigger = factory.build(taskWith(new TriggerDefinition.Simple(60, 3)));

        assertThat(trigger).isInstanceOf(SimpleTrigger.class);
        SimpleTrigger simple = (SimpleTrigger) trigger;
        assertThat(simple.getRepeatInterval()).isEqualTo(60_000L);
        assertThat(simple.getRepeatCount()).isEqualTo(3);
    }

    @Test
    void buildsCalendarIntervalTrigger() {
        Trigger trigger = factory.build(taskWith(new TriggerDefinition.CalendarInterval(2)));

        assertThat(trigger).isInstanceOf(CalendarIntervalTrigger.class);
        assertThat(((CalendarIntervalTrigger) trigger).getRepeatInterval()).isEqualTo(2);
    }

    @Test
    void buildsDailyTimeIntervalTrigger() {
        Trigger trigger = factory.build(
                taskWith(new TriggerDefinition.DailyTimeInterval(LocalTime.of(9, 0), LocalTime.of(17, 0), 15)));

        assertThat(trigger).isInstanceOf(DailyTimeIntervalTrigger.class);
        assertThat(((DailyTimeIntervalTrigger) trigger).getRepeatInterval()).isEqualTo(15);
    }

    @Test
    void attachesTheCalendarWhenTaskHasACalendarName() {
        Trigger trigger = factory.build(taskWithCalendar(new TriggerDefinition.Cron("0 0 8 * * ?"), "bankHolidays"));

        assertThat(trigger.getCalendarName()).isEqualTo("bankHolidays");
    }

    @Test
    void leavesCalendarNameNullWhenTaskHasNone() {
        Trigger trigger = factory.build(taskWith(new TriggerDefinition.Cron("0 0 8 * * ?")));

        assertThat(trigger.getCalendarName()).isNull();
    }

    @Test
    void calendarIntervalAnchorsOnStartAtInTaskTimezone() {
        Trigger t = factory.build(
                taskWith(new CalendarInterval(2, LocalDateTime.of(2026, 12, 8, 8, 0)), "Asia/Ho_Chi_Minh"));

        assertThat(TriggerUtils.computeFireTimes((OperableTrigger) t, null, 3))
                .extracting(Date::toInstant)
                .containsExactly(
                        Instant.parse("2026-12-08T01:00:00Z"),
                        Instant.parse("2026-12-10T01:00:00Z"),
                        Instant.parse("2026-12-12T01:00:00Z"));
    }

    @Test
    void calendarIntervalPastStartAtKeepsTimeOfDay() {
        Trigger t = factory.build(
                taskWith(new CalendarInterval(2, LocalDateTime.of(2026, 12, 1, 8, 0)), "Asia/Ho_Chi_Minh"));

        assertThat(t.getFireTimeAfter(Date.from(NOW))
                        .toInstant()
                        .atZone(ZoneId.of("Asia/Ho_Chi_Minh"))
                        .toLocalTime())
                .isEqualTo(LocalTime.of(8, 0));
    }

    @Test
    void simpleWithoutStartAtStartsAtClockNow() {
        assertThat(factory.build(taskWith(new Simple(60, -1), null))
                        .getStartTime()
                        .toInstant())
                .isEqualTo(NOW);
    }

    @Test
    void simpleStartAtIsInterpretedInTaskTimezone() {
        Trigger t =
                factory.build(taskWith(new Simple(60, -1, LocalDateTime.of(2026, 12, 8, 8, 0)), "Asia/Ho_Chi_Minh"));

        assertThat(t.getStartTime().toInstant()).isEqualTo(Instant.parse("2026-12-08T01:00:00Z"));
    }

    @Test
    void dailyIntervalUsesServerDefaultZone() {
        Trigger t = factory.build(taskWith(new DailyTimeInterval(LocalTime.of(8, 0), LocalTime.of(17, 30), 30), null));

        assertThat(t.getFireTimeAfter(Date.from(NOW))).isEqualTo(Date.from(Instant.parse("2026-12-07T13:00:00Z")));
    }
}
