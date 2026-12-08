package com.system.reportjob.presentation.dto.request;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import com.system.reportjob.domain.model.TriggerType;
import com.system.reportjob.infrastructure.common.ValidCron;

import io.swagger.v3.oas.annotations.media.Schema;

public record CreateTaskRequest(
        @NotBlank String name,
        @NotBlank String group,
        UUID jobDefinitionId,
        @NotNull TriggerType triggerType,
        @ValidCron String cronExpression,
        Integer intervalInSeconds,
        Integer repeatCount,
        Integer intervalInDays,
        Integer intervalInMinutes,
        // Jackson đọc LocalTime từ chuỗi "HH:mm:ss"; mặc định springdoc lại mô tả là object
        @Schema(type = "string", format = "time", example = "08:00:00") LocalTime startingDailyAt,
        @Schema(type = "string", format = "time", example = "17:30:00") LocalTime endingDailyAt,
        @Schema(type = "string", example = "2026-12-14T08:00:00") LocalDateTime startAt,
        String calendarName,
        String timezoneId,
        Integer priority,
        String description,
        @Valid NewJobDefinitionRequest newJobDefinition,
        Boolean startNow)
        implements TriggerFieldsRequest {}
