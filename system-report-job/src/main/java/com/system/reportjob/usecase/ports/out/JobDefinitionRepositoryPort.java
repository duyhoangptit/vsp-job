package com.system.reportjob.usecase.ports.out;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;

import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.JobDefinitionSummary;
import com.system.reportjob.domain.model.PageResult;

public interface JobDefinitionRepositoryPort {
    JobDefinition save(JobDefinition definition);

    Optional<JobDefinition> findById(UUID id);

    /** Lấy theo lô; id không tồn tại vắng mặt trong map. */
    Map<UUID, JobDefinition> findAllByIds(Collection<UUID> ids);

    void delete(UUID id);

    /** Từ khoá khớp job_type/description (không phân biệt hoa thường); sắp theo createdAt giảm dần. */
    PageResult<JobDefinitionSummary> search(String keyword, String jobType, Pageable pageable);

    Optional<JobDefinitionSummary> findSummaryById(UUID id);
}
