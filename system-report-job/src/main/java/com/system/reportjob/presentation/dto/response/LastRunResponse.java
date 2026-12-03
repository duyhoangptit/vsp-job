package com.system.reportjob.presentation.dto.response;

import java.time.Instant;
import java.util.UUID;

import com.system.reportjob.domain.model.ExecutionStatus;
import com.system.reportjob.domain.model.TaskExecutionRecord;

public record LastRunResponse(UUID id, ExecutionStatus status, Instant startTime, Long durationMs) {
    public static LastRunResponse from(TaskExecutionRecord record) {
        if (record == null) {
            return null;
        }
        return new LastRunResponse(record.id(), record.status(), record.startTime(), record.durationMs());
    }
}
