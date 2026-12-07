package com.system.reportjob.infrastructure.persistence.adapter;

import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.domain.model.PauseInfo;
import com.system.reportjob.domain.model.ScheduledTask;
import com.system.reportjob.domain.model.TriggerDefinition;
import com.system.reportjob.infrastructure.persistence.entity.JobDefinitionEntity;
import com.system.reportjob.infrastructure.persistence.entity.TaskEntity;
import com.system.reportjob.infrastructure.persistence.repository.JobDefinitionJpaRepository;
import com.system.reportjob.infrastructure.persistence.repository.TaskJpaRepository;
import com.system.reportjob.usecase.ports.out.TaskRepositoryPort;

@Component
public class TaskRepositoryAdapter implements TaskRepositoryPort {

    private final TaskJpaRepository jpaRepository;
    private final JobDefinitionJpaRepository jobDefinitionJpaRepository;

    public TaskRepositoryAdapter(
            TaskJpaRepository jpaRepository, JobDefinitionJpaRepository jobDefinitionJpaRepository) {
        this.jpaRepository = jpaRepository;
        this.jobDefinitionJpaRepository = jobDefinitionJpaRepository;
    }

    @Override
    @Transactional
    public ScheduledTask saveWithNewDefinition(ScheduledTask task, JobDefinition definition) {
        JobDefinitionEntity entity = new JobDefinitionEntity();
        entity.setId(definition.id());
        entity.setJobType(definition.jobType());
        entity.setExpression(definition.expression());
        entity.setDescription(definition.description());
        jobDefinitionJpaRepository.saveAndFlush(entity);
        // flush để vi phạm ràng buộc của task nổ ngay trong giao dịch này
        return toDomain(jpaRepository.saveAndFlush(toEntity(task)));
    }

    @Override
    public ScheduledTask save(ScheduledTask task) {
        TaskEntity entity = toEntity(task);
        // Domain không mang cột tạm dừng: giữ nguyên khi ghi đè một dòng đã tồn tại
        jpaRepository.findById(task.id()).ifPresent(existing -> {
            entity.setPausedBy(existing.getPausedBy());
            entity.setPausedAt(existing.getPausedAt());
        });
        return toDomain(jpaRepository.save(entity));
    }

    @Override
    public Optional<ScheduledTask> findById(UUID id) {
        return jpaRepository.findById(id).map(this::toDomain);
    }

    @Override
    public List<ScheduledTask> findAll() {
        return jpaRepository.findAll().stream().map(this::toDomain).toList();
    }

    @Override
    public PageResult<ScheduledTask> search(String keyword, Pageable pageable) {
        Page<TaskEntity> page = (keyword == null || keyword.isBlank())
                ? jpaRepository.findAll(pageable)
                : jpaRepository.findByNameContainingIgnoreCase(keyword, pageable);
        return new PageResult<>(
                page.getContent().stream().map(this::toDomain).toList(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages());
    }

    @Override
    public boolean existsByJobDefinitionId(UUID jobDefinitionId) {
        return jpaRepository.existsByJobDefinitionId(jobDefinitionId);
    }

    @Override
    public void delete(UUID id) {
        jpaRepository.deleteById(id);
    }

    @Override
    public void markPaused(UUID taskId, UUID actorId, Instant at) {
        jpaRepository.markPaused(taskId, actorId, at);
    }

    @Override
    public void clearPaused(UUID taskId) {
        jpaRepository.clearPaused(taskId);
    }

    @Override
    public Map<UUID, PauseInfo> pauseInfo(Collection<UUID> taskIds) {
        Map<UUID, PauseInfo> result = new HashMap<>();
        jpaRepository.findAllById(taskIds).stream()
                .filter(e -> e.getPausedAt() != null)
                .forEach(e -> result.put(e.getId(), new PauseInfo(e.getPausedBy(), e.getPausedAt())));
        return result;
    }

    private TaskEntity toEntity(ScheduledTask task) {
        TaskEntity entity = new TaskEntity();
        entity.setId(task.id());
        entity.setName(task.name());
        entity.setTaskGroup(task.group());
        entity.setJobDefinitionId(task.jobDefinitionId());
        entity.setTimezoneId(task.timezoneId());
        entity.setPriority(task.priority());
        entity.setDescription(task.description());
        entity.setCalendarName(task.calendarName());
        entity.setTriggerType(task.trigger().type());
        switch (task.trigger()) {
            case TriggerDefinition.Cron c -> entity.setCronExpression(c.cronExpression());
            case TriggerDefinition.Simple s -> {
                entity.setIntervalInSeconds(s.intervalInSeconds());
                entity.setRepeatCount(s.repeatCount());
                entity.setStartAt(s.startAt());
            }
            case TriggerDefinition.CalendarInterval ci -> {
                entity.setIntervalInDays(ci.intervalInDays());
                entity.setStartAt(ci.startAt());
            }
            case TriggerDefinition.DailyTimeInterval d -> {
                entity.setStartingDailyAt(d.startingDailyAt());
                entity.setEndingDailyAt(d.endingDailyAt());
                entity.setIntervalInMinutes(d.intervalInMinutes());
            }
        }
        return entity;
    }

    private ScheduledTask toDomain(TaskEntity entity) {
        TriggerDefinition trigger =
                switch (entity.getTriggerType()) {
                    case CRON -> new TriggerDefinition.Cron(entity.getCronExpression());
                    case SIMPLE -> new TriggerDefinition.Simple(
                            entity.getIntervalInSeconds(), entity.getRepeatCount(), entity.getStartAt());
                    case CALENDAR_INTERVAL -> new TriggerDefinition.CalendarInterval(
                            entity.getIntervalInDays(), entity.getStartAt());
                    case DAILY_TIME_INTERVAL -> new TriggerDefinition.DailyTimeInterval(
                            entity.getStartingDailyAt(), entity.getEndingDailyAt(), entity.getIntervalInMinutes());
                };
        return new ScheduledTask(
                entity.getId(),
                entity.getName(),
                entity.getTaskGroup(),
                entity.getJobDefinitionId(),
                trigger,
                entity.getCalendarName(),
                entity.getTimezoneId(),
                entity.getPriority(),
                entity.getDescription());
    }
}
