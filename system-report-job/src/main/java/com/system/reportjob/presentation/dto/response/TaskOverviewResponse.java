package com.system.reportjob.presentation.dto.response;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.UUID;

import com.system.reportjob.domain.model.ScheduledTask;
import com.system.reportjob.domain.model.TaskOverview;
import com.system.reportjob.domain.model.TriggerDefinition;
import com.system.reportjob.domain.model.TriggerState;
import com.system.reportjob.domain.model.TriggerType;

import io.swagger.v3.oas.annotations.media.Schema;

public record TaskOverviewResponse(
        UUID id,
        String name,
        String group,
        UUID jobDefinitionId,
        String description,
        Integer priority,
        String jobType,
        String jobDescription,
        TriggerType triggerType,
        String cronExpression,
        Integer intervalInSeconds,
        Integer repeatCount,
        Integer intervalInMinutes,
        Integer intervalInDays,
        // Jackson ghi LocalTime thành chuỗi "HH:mm:ss"; mặc định springdoc lại mô tả là object
        @Schema(type = "string", format = "time", example = "08:00:00") LocalTime startingDailyAt,
        @Schema(type = "string", format = "time", example = "17:30:00") LocalTime endingDailyAt,
        LocalDateTime startAt,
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
        LocalDateTime startAt = null;
        TriggerType type = null;
        if (trigger != null) {
            type = trigger.type();
            switch (trigger) {
                case TriggerDefinition.Cron c -> cron = c.cronExpression();
                case TriggerDefinition.Simple s -> {
                    seconds = s.intervalInSeconds();
                    repeat = s.repeatCount();
                    startAt = s.startAt();
                }
                case TriggerDefinition.CalendarInterval ci -> {
                    days = ci.intervalInDays();
                    startAt = ci.startAt();
                }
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
                task.priority(),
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
                startAt,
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
