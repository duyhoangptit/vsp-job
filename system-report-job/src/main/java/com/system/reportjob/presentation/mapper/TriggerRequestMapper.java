package com.system.reportjob.presentation.mapper;

import java.time.LocalDateTime;
import java.time.LocalTime;

import com.system.reportjob.domain.model.TriggerDefinition;
import com.system.reportjob.domain.model.TriggerType;

public final class TriggerRequestMapper {

    private TriggerRequestMapper() {}

    public static TriggerDefinition toTrigger(
            TriggerType type,
            String cronExpression,
            Integer intervalInSeconds,
            Integer repeatCount,
            Integer intervalInDays,
            Integer intervalInMinutes,
            LocalTime startingDailyAt,
            LocalTime endingDailyAt,
            LocalDateTime startAt) {
        return switch (type) {
            case CRON -> new TriggerDefinition.Cron(require(cronExpression, "cronExpression", type));
            case SIMPLE -> new TriggerDefinition.Simple(
                    require(intervalInSeconds, "intervalInSeconds", type),
                    require(repeatCount, "repeatCount", type),
                    startAt);
            case CALENDAR_INTERVAL -> new TriggerDefinition.CalendarInterval(
                    require(intervalInDays, "intervalInDays", type), startAt);
            case DAILY_TIME_INTERVAL -> new TriggerDefinition.DailyTimeInterval(
                    require(startingDailyAt, "startingDailyAt", type),
                    require(endingDailyAt, "endingDailyAt", type),
                    require(intervalInMinutes, "intervalInMinutes", type));
        };
    }

    /** Các field payload của trigger là optional trong DTO — thiếu thì trả 400 thay vì NPE/500. */
    private static <T> T require(T value, String field, TriggerType triggerType) {
        if (value == null) {
            throw new IllegalArgumentException(field + " là bắt buộc với triggerType " + triggerType);
        }
        return value;
    }
}
