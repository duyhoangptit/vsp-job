package com.system.reportjob.infrastructure.scheduler;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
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
        trigger = rollPastStartAt(trigger, zone);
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

    /**
     * startAt đã qua bị dời tới mốc thẳng hàng đầu tiên >= now: Quartz tính lịch từ startTime (preview sẽ liệt kê
     * mốc đã qua) và misfire SMART của CALENDAR_INTERVAL là FIRE_ONCE_NOW — mỗi lần dựng lại trigger với startAt cũ
     * sẽ chạy job ngay. CALENDAR_INTERVAL bước theo nguyên số {@code intervalInDays} trong múi giờ task (giữ giờ
     * trong ngày qua DST); SIMPLE bước theo nguyên số {@code intervalInSeconds} và trừ số lần lặp hữu hạn tương ứng.
     *
     * @throws ScheduleExhaustedException SIMPLE hữu hạn đã hết lần chạy
     */
    private TriggerDefinition rollPastStartAt(TriggerDefinition trigger, ZoneId zone) {
        Instant now = clock.instant();
        if (trigger instanceof TriggerDefinition.Simple s && isPast(s.startAt(), zone, now)) {
            Instant start = s.startAt().atZone(zone).toInstant();
            long intervalMillis = s.intervalInSeconds() * 1000L;
            long elapsed = now.toEpochMilli() - start.toEpochMilli();
            long skipped = (elapsed + intervalMillis - 1) / intervalMillis;
            int repeatCount = s.repeatCount();
            if (repeatCount >= 0) {
                if (skipped > repeatCount) {
                    throw new ScheduleExhaustedException();
                }
                repeatCount -= (int) skipped;
            }
            LocalDateTime rolled = LocalDateTime.ofInstant(start.plusMillis(skipped * intervalMillis), zone);
            return new TriggerDefinition.Simple(s.intervalInSeconds(), repeatCount, rolled);
        }
        if (trigger instanceof TriggerDefinition.CalendarInterval ci && isPast(ci.startAt(), zone, now)) {
            long days = ChronoUnit.DAYS.between(ci.startAt().toLocalDate(), LocalDate.ofInstant(now, zone));
            long steps = Math.max(0, days / ci.intervalInDays());
            ZonedDateTime candidate = ci.startAt().atZone(zone).plusDays(steps * ci.intervalInDays());
            while (candidate.toInstant().isBefore(now)) {
                steps++;
                candidate = ci.startAt().atZone(zone).plusDays(steps * ci.intervalInDays());
            }
            return new TriggerDefinition.CalendarInterval(ci.intervalInDays(), candidate.toLocalDateTime());
        }
        return trigger;
    }

    private static boolean isPast(LocalDateTime startAt, ZoneId zone, Instant now) {
        return startAt != null && startAt.atZone(zone).toInstant().isBefore(now);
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
