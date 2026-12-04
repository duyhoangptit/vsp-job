package com.system.reportjob.presentation.dto.response;

import java.time.Instant;
import java.util.UUID;

import com.system.reportjob.domain.model.ExecutionStatus;
import com.system.reportjob.domain.model.TaskExecutionRecord;
import com.system.reportjob.domain.model.TriggerSource;

public record TaskExecutionHistoryResponse(
        UUID id,
        UUID taskId,
        String taskName,
        Instant startTime,
        Instant endTime,
        String exceptionMessage,
        ExecutionStatus status,
        TriggerSource triggerSource,
        UUID triggeredBy,
        Long durationMs,
        String message) {
    public static TaskExecutionHistoryResponse from(TaskExecutionRecord record) {
        return new TaskExecutionHistoryResponse(
                record.id(),
                record.taskId(),
                record.taskName(),
                record.startTime(),
                record.endTime(),
                record.exceptionMessage(),
                record.status(),
                record.triggerSource(),
                record.triggeredBy(),
                record.durationMs(),
                record.message());
    }
}
