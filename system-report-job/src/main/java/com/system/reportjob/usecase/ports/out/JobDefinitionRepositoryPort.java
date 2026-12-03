package com.system.reportjob.usecase.ports.out;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.system.reportjob.domain.model.JobDefinition;

public interface JobDefinitionRepositoryPort {
    JobDefinition save(JobDefinition definition);

    Optional<JobDefinition> findById(UUID id);

    /** Lấy theo lô; id không tồn tại vắng mặt trong map. */
    Map<UUID, JobDefinition> findAllByIds(Collection<UUID> ids);

    void delete(UUID id);
}
