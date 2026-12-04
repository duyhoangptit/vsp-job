package com.system.reportjob.infrastructure.persistence.adapter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.criteria.Predicate;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.system.reportjob.domain.model.ExecutionStatus;
import com.system.reportjob.domain.model.HistoryQuery;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.domain.model.TaskExecutionRecord;
import com.system.reportjob.domain.model.TriggerSource;
import com.system.reportjob.infrastructure.persistence.entity.TaskExecutionHistoryEntity;
import com.system.reportjob.infrastructure.persistence.repository.TaskExecutionHistoryJpaRepository;
import com.system.reportjob.usecase.ports.out.TaskExecutionHistoryRepositoryPort;

@Component
public class TaskExecutionHistoryRepositoryAdapter implements TaskExecutionHistoryRepositoryPort {

    static final String ABANDONED_BY_INSTANCE = "Bị bỏ dở: pod dừng giữa chừng";
    static final String ABANDONED_BY_TIMEOUT = "Bị bỏ dở: quá thời gian";

    private final TaskExecutionHistoryJpaRepository jpaRepository;

    public TaskExecutionHistoryRepositoryAdapter(TaskExecutionHistoryJpaRepository jpaRepository) {
        this.jpaRepository = jpaRepository;
    }

    @Override
    public TaskExecutionRecord save(TaskExecutionRecord record) {
        TaskExecutionHistoryEntity entity = new TaskExecutionHistoryEntity();
        entity.setId(record.id() != null ? record.id() : UUID.randomUUID());
        entity.setTaskId(record.taskId());
        entity.setTaskName(record.taskName());
        entity.setStartTime(record.startTime());
        entity.setEndTime(record.endTime());
        entity.setStatus(record.status() != null ? record.status() : ExecutionStatus.SUCCEEDED);
        entity.setTriggerSource(record.triggerSource() != null ? record.triggerSource() : TriggerSource.SCHEDULED);
        entity.setTriggeredBy(record.triggeredBy());
        entity.setRequestId(record.requestId());
        entity.setInstanceId(record.instanceId());
        entity.setExceptionMessage(record.message());
        entity.setResultSummary(record.resultSummary());
        entity.setErrorType(record.errorType());
        entity.setErrorDetail(record.errorDetail());
        return toDomain(jpaRepository.save(entity));
    }

    @Override
    @Transactional
    public void finish(
            UUID id,
            ExecutionStatus status,
            Instant endTime,
            String message,
            Map<String, Object> resultSummary,
            String errorType,
            String errorDetail) {
        jpaRepository.finish(id, status, endTime, message, resultSummary, errorType, errorDetail);
    }

    @Override
    public Optional<TaskExecutionRecord> findById(UUID id) {
        return jpaRepository.findById(id).map(this::toDomain);
    }

    @Override
    public PageResult<TaskExecutionRecord> search(HistoryQuery query, Pageable pageable) {
        Pageable effective = pageable.getSort().isSorted()
                ? pageable
                : PageRequest.of(
                        pageable.getPageNumber(), pageable.getPageSize(), Sort.by(Sort.Direction.DESC, "startTime"));
        Page<TaskExecutionHistoryEntity> page = jpaRepository.findAll(toSpecification(query), effective);
        return new PageResult<>(
                page.getContent().stream().map(this::toDomain).toList(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages());
    }

    @Override
    public Map<UUID, TaskExecutionRecord> latestByTaskIds(Collection<UUID> taskIds) {
        Map<UUID, TaskExecutionRecord> result = new HashMap<>();
        if (taskIds == null || taskIds.isEmpty()) {
            return result;
        }
        for (TaskExecutionHistoryEntity entity : jpaRepository.findLatestByTaskIds(taskIds)) {
            result.merge(entity.getTaskId(), toDomain(entity), (a, b) -> a);
        }
        return result;
    }

    @Override
    @Transactional
    public int abandonRunning(String instanceId, Instant at) {
        return jpaRepository.abandonRunning(instanceId, at, ABANDONED_BY_INSTANCE);
    }

    @Override
    @Transactional
    public int abandonRunningStartedBefore(Instant cutoff, Instant at) {
        return jpaRepository.abandonRunningStartedBefore(cutoff, at, ABANDONED_BY_TIMEOUT);
    }

    private Specification<TaskExecutionHistoryEntity> toSpecification(HistoryQuery q) {
        return (root, cq, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (q != null) {
                if (q.taskId() != null) {
                    predicates.add(cb.equal(root.get("taskId"), q.taskId()));
                }
                if (q.taskName() != null && !q.taskName().isBlank()) {
                    predicates.add(cb.like(
                            cb.lower(root.get("taskName")), "%" + q.taskName().toLowerCase() + "%"));
                }
                if (q.status() != null) {
                    predicates.add(cb.equal(root.get("status"), q.status()));
                }
                if (q.triggerSource() != null) {
                    predicates.add(cb.equal(root.get("triggerSource"), q.triggerSource()));
                }
                if (q.from() != null) {
                    predicates.add(cb.greaterThanOrEqualTo(root.<Instant>get("startTime"), q.from()));
                }
                if (q.to() != null) {
                    predicates.add(cb.lessThanOrEqualTo(root.<Instant>get("startTime"), q.to()));
                }
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private TaskExecutionRecord toDomain(TaskExecutionHistoryEntity entity) {
        return new TaskExecutionRecord(
                entity.getId(),
                entity.getTaskId(),
                entity.getTaskName(),
                entity.getStartTime(),
                entity.getEndTime(),
                entity.getStatus(),
                entity.getTriggerSource(),
                entity.getTriggeredBy(),
                entity.getRequestId(),
                entity.getInstanceId(),
                entity.getExceptionMessage(),
                entity.getResultSummary(),
                entity.getErrorType(),
                entity.getErrorDetail());
    }
}
