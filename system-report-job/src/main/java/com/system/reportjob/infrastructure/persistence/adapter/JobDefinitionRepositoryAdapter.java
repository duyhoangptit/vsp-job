package com.system.reportjob.infrastructure.persistence.adapter;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.JobDefinitionSummary;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.infrastructure.persistence.entity.JobDefinitionEntity;
import com.system.reportjob.infrastructure.persistence.repository.JobDefinitionJpaRepository;
import com.system.reportjob.infrastructure.persistence.repository.TaskJpaRepository;
import com.system.reportjob.usecase.ports.out.JobDefinitionRepositoryPort;

@Component
public class JobDefinitionRepositoryAdapter implements JobDefinitionRepositoryPort {

    private final JobDefinitionJpaRepository jpaRepository;

    private final TaskJpaRepository taskJpaRepository;

    public JobDefinitionRepositoryAdapter(
            JobDefinitionJpaRepository jpaRepository, TaskJpaRepository taskJpaRepository) {
        this.jpaRepository = jpaRepository;
        this.taskJpaRepository = taskJpaRepository;
    }

    @Override
    public JobDefinition save(JobDefinition definition) {
        JobDefinitionEntity entity = toEntity(definition);
        return toDomain(jpaRepository.save(entity));
    }

    @Override
    public Optional<JobDefinition> findById(UUID id) {
        return jpaRepository.findById(id).map(this::toDomain);
    }

    @Override
    public Map<UUID, JobDefinition> findAllByIds(Collection<UUID> ids) {
        Map<UUID, JobDefinition> result = new HashMap<>();
        jpaRepository.findAllById(ids).forEach(e -> result.put(e.getId(), toDomain(e)));
        return result;
    }

    @Override
    public void delete(UUID id) {
        jpaRepository.deleteById(id);
    }

    @Override
    public PageResult<JobDefinitionSummary> search(String keyword, String jobType, Pageable pageable) {
        String pattern = keyword == null || keyword.isBlank()
                ? "%"
                : "%" + keyword.trim().toLowerCase(java.util.Locale.ROOT) + "%";
        String type = jobType == null || jobType.isBlank() ? null : jobType;
        Pageable sorted = PageRequest.of(
                pageable.getPageNumber(),
                pageable.getPageSize(),
                Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by("id")));
        Page<JobDefinitionEntity> page = jpaRepository.search(pattern, type, sorted);
        Map<UUID, Long> counts = countTasks(page.getContent());
        List<JobDefinitionSummary> content = page.getContent().stream()
                .map(e -> new JobDefinitionSummary(toDomain(e), counts.getOrDefault(e.getId(), 0L)))
                .toList();
        return new PageResult<>(
                content, page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    @Override
    public Optional<JobDefinitionSummary> findSummaryById(UUID id) {
        return jpaRepository
                .findById(id)
                .map(e -> new JobDefinitionSummary(
                        toDomain(e), countTasks(List.of(e)).getOrDefault(e.getId(), 0L)));
    }

    private Map<UUID, Long> countTasks(List<JobDefinitionEntity> entities) {
        if (entities.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Long> counts = new HashMap<>();
        taskJpaRepository
                .countByJobDefinitionIds(
                        entities.stream().map(JobDefinitionEntity::getId).toList())
                .forEach(row -> counts.put((UUID) row[0], (Long) row[1]));
        return counts;
    }

    private JobDefinitionEntity toEntity(JobDefinition definition) {
        JobDefinitionEntity entity = new JobDefinitionEntity();
        entity.setId(definition.id());
        entity.setJobType(definition.jobType());
        entity.setExpression(definition.expression());
        entity.setDescription(definition.description());
        return entity;
    }

    private JobDefinition toDomain(JobDefinitionEntity entity) {
        return new JobDefinition(entity.getId(), entity.getJobType(), entity.getExpression(), entity.getDescription());
    }
}
