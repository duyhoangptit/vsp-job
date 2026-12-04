package com.system.reportjob.domain.model;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record TaskExecutionRecord(
        UUID id,
        UUID taskId,
        String taskName,
        Instant startTime,
        Instant endTime,
        ExecutionStatus status,
        TriggerSource triggerSource,
        UUID triggeredBy,
        String requestId,
        String instanceId,
        String message,
        Map<String, Object> resultSummary,
        String errorType,
        String errorDetail) {

    public TaskExecutionRecord(
            UUID id, UUID taskId, String taskName, Instant startTime, Instant endTime, String exceptionMessage) {
        this(
                id,
                taskId,
                taskName,
                startTime,
                endTime,
                exceptionMessage == null ? ExecutionStatus.SUCCEEDED : ExecutionStatus.FAILED,
                TriggerSource.SCHEDULED,
                null,
                null,
                null,
                exceptionMessage,
                null,
                null,
                null);
    }

    /** Legacy accessor: the message is the exception message for failed runs. */
    public String exceptionMessage() {
        return message;
    }

    public Long durationMs() {
        if (startTime == null || endTime == null) {
            return null;
        }
        return Duration.between(startTime, endTime).toMillis();
    }
}
