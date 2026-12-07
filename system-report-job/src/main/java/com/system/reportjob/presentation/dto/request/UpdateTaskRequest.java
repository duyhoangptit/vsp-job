package com.system.reportjob.presentation.dto.request;

import java.time.LocalDateTime;
import java.time.LocalTime;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import com.system.reportjob.domain.model.TriggerType;
import com.system.reportjob.infrastructure.common.ValidCron;

import io.swagger.v3.oas.annotations.media.Schema;

/** Sửa task: không đổi job definition; {@code calendarName} giữ giá trị đang lưu. */
public record UpdateTaskRequest(
        @NotBlank String name,
        @NotBlank String group,
        @NotNull TriggerType triggerType,
        @ValidCron String cronExpression,
        Integer intervalInSeconds,
        Integer repeatCount,
        Integer intervalInDays,
        Integer intervalInMinutes,
        @Schema(type = "string", format = "time", example = "08:00:00") LocalTime startingDailyAt,
        @Schema(type = "string", format = "time", example = "17:30:00") LocalTime endingDailyAt,
        @Schema(type = "string", example = "2026-12-14T08:00:00") LocalDateTime startAt,
        String timezoneId,
        Integer priority,
        String description)
        implements TriggerFieldsRequest {}
