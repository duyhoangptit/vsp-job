package com.system.reportjob.infrastructure.scheduler;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Date;
import java.util.TimeZone;

import org.quartz.CalendarIntervalScheduleBuilder;
import org.quartz.CronScheduleBuilder;
import org.quartz.DailyTimeIntervalScheduleBuilder;
import org.quartz.SimpleScheduleBuilder;
import org.quartz.TimeOfDay;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.quartz.TriggerKey;
import org.springframework.stereotype.Component;

import com.system.reportjob.domain.model.ScheduledTask;
import com.system.reportjob.domain.model.TaskTimezone;
import com.system.reportjob.domain.model.TriggerDefinition;

@Component
public class QuartzTriggerFactory {

    private final Clock clock;

    public QuartzTriggerFactory(Clock clock) {
        this.clock = clock;
    }

    public Trigger build(ScheduledTask task) {
        TriggerBuilder<Trigger> builder = TriggerBuilder.newTrigger().forJob(QuartzIdentifiers.jobKey(task.id()));
        if (task.priority() != null) {
            builder = builder.withPriority(task.priority());
        }
        if (task.calendarName() != null && !task.calendarName().isBlank()) {
            builder = builder.modifiedByCalendar(task.calendarName());
        }
        return assemble(builder, QuartzIdentifiers.triggerKey(task.id()), task.trigger(), task.timezoneId());
    }

    /** Trigger không gắn job/calendar — dùng để tính trước các mốc fire (preview). */
    public Trigger buildFor(TriggerKey key, TriggerDefinition trigger, String timezoneId) {
        return assemble(TriggerBuilder.newTrigger(), key, trigger, timezoneId);
    }

    private Trigger assemble(
            TriggerBuilder<Trigger> builder, TriggerKey key, TriggerDefinition trigger, String timezoneId) {
        ZoneId zone = TaskTimezone.resolve(timezoneId);
        TimeZone timeZone = TimeZone.getTimeZone(zone);
        builder = builder.withIdentity(key).startAt(Date.from(startInstant(trigger, zone)));

        Trigger built =
                switch (trigger) {
                    case TriggerDefinition.Cron c -> builder.withSchedule(
                                    CronScheduleBuilder.cronSchedule(c.cronExpression())
                                            .inTimeZone(timeZone)
                                            .withMisfireHandlingInstructionFireAndProceed())
                            .build();
                    case TriggerDefinition.Simple s -> builder.withSchedule(SimpleScheduleBuilder.simpleSchedule()
                                    .withIntervalInSeconds(s.intervalInSeconds())
                                    .withRepeatCount(s.repeatCount()))
                            .build();
                    case TriggerDefinition.CalendarInterval ci -> builder.withSchedule(
                                    CalendarIntervalScheduleBuilder.calendarIntervalSchedule()
                                            .withIntervalInDays(ci.intervalInDays())
                                            .inTimeZone(timeZone))
                            .build();
                        // Không áp múi giờ task: Quartz 2.5.2 không có API múi giờ cho DailyTimeIntervalTrigger,
                        // nó chạy theo múi giờ mặc định của JVM (xem spec mục 4.0, phần điều chỉnh).
                    case TriggerDefinition.DailyTimeInterval d -> builder.withSchedule(
                                    DailyTimeIntervalScheduleBuilder.dailyTimeIntervalSchedule()
                                            .startingDailyAt(new TimeOfDay(
                                                    d.startingDailyAt().getHour(),
                                                    d.startingDailyAt().getMinute()))
                                            .endingDailyAt(new TimeOfDay(
                                                    d.endingDailyAt().getHour(),
                                                    d.endingDailyAt().getMinute()))
                                            .withIntervalInMinutes(d.intervalInMinutes()))
                            .build();
                };
        return built;
    }

    private Instant startInstant(TriggerDefinition trigger, ZoneId zone) {
        return switch (trigger) {
            case TriggerDefinition.Simple s -> s.startAt() != null
                    ? s.startAt().atZone(zone).toInstant()
                    : clock.instant();
            case TriggerDefinition.CalendarInterval ci -> ci.startAt() != null
                    ? ci.startAt().atZone(zone).toInstant()
                    : clock.instant();
            default -> clock.instant();
        };
    }
}
