package com.system.reportjob.presentation.dto.response;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import com.system.reportjob.domain.model.ExecutionStatus;
import com.system.reportjob.domain.model.TaskExecutionRecord;
import com.system.reportjob.domain.model.TriggerSource;

public record TaskExecutionDetailResponse(
        UUID id,
        UUID taskId,
        String taskName,
        Instant startTime,
        Instant endTime,
        Long durationMs,
        ExecutionStatus status,
        TriggerSource triggerSource,
        UUID triggeredBy,
        String requestId,
        String instanceId,
        String message,
        Map<String, Object> resultSummary,
        String errorType,
        String errorDetail) {
    public static TaskExecutionDetailResponse from(TaskExecutionRecord r) {
        return new TaskExecutionDetailResponse(
                r.id(),
                r.taskId(),
                r.taskName(),
                r.startTime(),
                r.endTime(),
                r.durationMs(),
                r.status(),
                r.triggerSource(),
                r.triggeredBy(),
                r.requestId(),
                r.instanceId(),
                r.message(),
                r.resultSummary(),
                r.errorType(),
                r.errorDetail());
    }
}
