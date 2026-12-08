package com.system.reportjob.usecase.ports.in;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Pageable;

import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.JobDefinitionSummary;
import com.system.reportjob.domain.model.JobTypeInfo;
import com.system.reportjob.domain.model.PageResult;

public interface JobDefinitionUseCase {
    JobDefinition create(CreateJobDefinitionCommand command);

    JobDefinition update(UUID id, UpdateJobDefinitionCommand command);

    void delete(UUID id);

    PageResult<JobDefinitionSummary> search(String keyword, String jobType, Pageable pageable);

    JobDefinitionSummary get(UUID id);

    List<JobTypeInfo> jobTypes();
}
