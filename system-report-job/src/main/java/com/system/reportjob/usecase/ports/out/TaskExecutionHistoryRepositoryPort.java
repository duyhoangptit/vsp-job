package com.system.reportjob.usecase.ports.out;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;

import com.system.reportjob.domain.model.ExecutionStatus;
import com.system.reportjob.domain.model.HistoryQuery;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.domain.model.TaskExecutionRecord;

public interface TaskExecutionHistoryRepositoryPort {
    TaskExecutionRecord save(TaskExecutionRecord record);

    /** Completes a RUNNING row; no-op when the row is no longer RUNNING. */
    void finish(
            UUID id,
            ExecutionStatus status,
            Instant endTime,
            String message,
            Map<String, Object> resultSummary,
            String errorType,
            String errorDetail);

    Optional<TaskExecutionRecord> findById(UUID id);

    PageResult<TaskExecutionRecord> search(HistoryQuery query, Pageable pageable);

    default PageResult<TaskExecutionRecord> search(String taskName, Pageable pageable) {
        return search(new HistoryQuery(null, taskName, null, null, null, null), pageable);
    }

    Map<UUID, TaskExecutionRecord> latestByTaskIds(Collection<UUID> taskIds);

    int abandonRunning(String instanceId, Instant at);

    int abandonRunningStartedBefore(Instant cutoff, Instant at);
}
