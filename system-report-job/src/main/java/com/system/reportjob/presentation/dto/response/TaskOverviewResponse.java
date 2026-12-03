package com.system.reportjob.presentation.dto.response;

import java.time.Instant;
import java.time.LocalTime;
import java.util.UUID;

import com.system.reportjob.domain.model.ScheduledTask;
import com.system.reportjob.domain.model.TaskOverview;
import com.system.reportjob.domain.model.TriggerDefinition;
import com.system.reportjob.domain.model.TriggerState;
import com.system.reportjob.domain.model.TriggerType;

public record TaskOverviewResponse(
        UUID id,
        String name,
        String group,
        UUID jobDefinitionId,
        String description,
        String jobType,
        String jobDescription,
        TriggerType triggerType,
        String cronExpression,
        Integer intervalInSeconds,
        Integer repeatCount,
        Integer intervalInMinutes,
        Integer intervalInDays,
        LocalTime startingDailyAt,
        LocalTime endingDailyAt,
        String timezoneId,
        String calendarName,
        TriggerState state,
        Instant previousFireTime,
        Instant nextFireTime,
        UUID pausedBy,
        Instant pausedAt,
        LastRunResponse lastRun) {

    public static TaskOverviewResponse from(TaskOverview o) {
        ScheduledTask task = o.task();
        TriggerDefinition trigger = task.trigger();
        String cron = null;
        Integer seconds = null;
        Integer repeat = null;
        Integer minutes = null;
        Integer days = null;
        LocalTime start = null;
        LocalTime end = null;
        TriggerType type = null;
        if (trigger != null) {
            type = trigger.type();
            switch (trigger) {
                case TriggerDefinition.Cron c -> cron = c.cronExpression();
                case TriggerDefinition.Simple s -> {
                    seconds = s.intervalInSeconds();
                    repeat = s.repeatCount();
                }
                case TriggerDefinition.CalendarInterval ci -> days = ci.intervalInDays();
                case TriggerDefinition.DailyTimeInterval d -> {
                    start = d.startingDailyAt();
                    end = d.endingDailyAt();
                    minutes = d.intervalInMinutes();
                }
            }
        }
        return new TaskOverviewResponse(
                task.id(),
                task.name(),
                task.group(),
                task.jobDefinitionId(),
                task.description(),
                o.definition() == null ? null : o.definition().jobType(),
                o.definition() == null ? null : o.definition().description(),
                type,
                cron,
                seconds,
                repeat,
                minutes,
                days,
                start,
                end,
                task.timezoneId(),
                task.calendarName(),
                o.state(),
                o.fireTimes() == null ? null : o.fireTimes().previous(),
                o.fireTimes() == null ? null : o.fireTimes().next(),
                o.pausedBy(),
                o.pausedAt(),
                LastRunResponse.from(o.lastRun()));
    }
}
