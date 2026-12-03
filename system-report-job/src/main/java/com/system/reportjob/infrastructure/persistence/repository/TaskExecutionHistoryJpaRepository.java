package com.system.reportjob.infrastructure.persistence.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.system.reportjob.domain.model.ExecutionStatus;
import com.system.reportjob.infrastructure.persistence.entity.TaskExecutionHistoryEntity;

public interface TaskExecutionHistoryJpaRepository
        extends JpaRepository<TaskExecutionHistoryEntity, UUID>, JpaSpecificationExecutor<TaskExecutionHistoryEntity> {

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            """
			update TaskExecutionHistoryEntity e
			set e.status = :status, e.endTime = :endTime, e.exceptionMessage = :message,
				e.resultSummary = :resultSummary, e.errorType = :errorType, e.errorDetail = :errorDetail
			where e.id = :id and e.status = com.system.reportjob.domain.model.ExecutionStatus.RUNNING
			""")
    int finish(
            @Param("id") UUID id,
            @Param("status") ExecutionStatus status,
            @Param("endTime") Instant endTime,
            @Param("message") String message,
            @Param("resultSummary") Map<String, Object> resultSummary,
            @Param("errorType") String errorType,
            @Param("errorDetail") String errorDetail);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            """
			update TaskExecutionHistoryEntity e
			set e.status = com.system.reportjob.domain.model.ExecutionStatus.ABANDONED,
				e.endTime = :at, e.exceptionMessage = :message
			where e.status = com.system.reportjob.domain.model.ExecutionStatus.RUNNING
			and e.instanceId = :instanceId
			""")
    int abandonRunning(
            @Param("instanceId") String instanceId, @Param("at") Instant at, @Param("message") String message);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            """
			update TaskExecutionHistoryEntity e
			set e.status = com.system.reportjob.domain.model.ExecutionStatus.ABANDONED,
				e.endTime = :at, e.exceptionMessage = :message
			where e.status = com.system.reportjob.domain.model.ExecutionStatus.RUNNING
			and e.startTime < :cutoff
			""")
    int abandonRunningStartedBefore(
            @Param("cutoff") Instant cutoff, @Param("at") Instant at, @Param("message") String message);

    @Query(
            """
			select e from TaskExecutionHistoryEntity e
			where e.taskId in :taskIds
			and e.startTime = (select max(x.startTime) from TaskExecutionHistoryEntity x where x.taskId = e.taskId)
			""")
    List<TaskExecutionHistoryEntity> findLatestByTaskIds(@Param("taskIds") Collection<UUID> taskIds);
}
