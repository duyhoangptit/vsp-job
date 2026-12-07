package com.system.reportjob.usecase.service;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import com.system.reportjob.domain.exception.JobDefinitionInUseException;
import com.system.reportjob.domain.exception.JobDefinitionNotFoundException;
import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.JobDefinitionSummary;
import com.system.reportjob.domain.model.JobTypeInfo;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.usecase.ports.in.CreateJobDefinitionCommand;
import com.system.reportjob.usecase.ports.in.JobDefinitionUseCase;
import com.system.reportjob.usecase.ports.in.UpdateJobDefinitionCommand;
import com.system.reportjob.usecase.ports.out.JobActionExecutorPort;
import com.system.reportjob.usecase.ports.out.JobDefinitionRepositoryPort;
import com.system.reportjob.usecase.ports.out.TaskRepositoryPort;

@Service
public class JobDefinitionService implements JobDefinitionUseCase {

    private final JobDefinitionRepositoryPort repositoryPort;
    private final TaskRepositoryPort taskRepositoryPort;
    private final JobActionExecutorPort jobActionExecutorPort;

    public JobDefinitionService(
            JobDefinitionRepositoryPort repositoryPort,
            TaskRepositoryPort taskRepositoryPort,
            JobActionExecutorPort jobActionExecutorPort) {
        this.repositoryPort = repositoryPort;
        this.taskRepositoryPort = taskRepositoryPort;
        this.jobActionExecutorPort = jobActionExecutorPort;
    }

    /** Expression trắng được coi như không có (null). */
    public static String normalizeExpression(String expression) {
        return expression == null || expression.isBlank() ? null : expression;
    }

    @Override
    public JobDefinition create(CreateJobDefinitionCommand command) {
        String expression = normalizeExpression(command.expression());
        jobActionExecutorPort.validate(command.jobType(), expression);
        JobDefinition definition =
                new JobDefinition(UUID.randomUUID(), command.jobType(), expression, command.description());
        return repositoryPort.save(definition);
    }

    @Override
    public JobDefinition update(UUID id, UpdateJobDefinitionCommand command) {
        repositoryPort.findById(id).orElseThrow(() -> new JobDefinitionNotFoundException(id));
        String expression = normalizeExpression(command.expression());
        jobActionExecutorPort.validate(command.jobType(), expression);
        JobDefinition updated = new JobDefinition(id, command.jobType(), expression, command.description());
        return repositoryPort.save(updated);
    }

    @Override
    public PageResult<JobDefinitionSummary> search(String keyword, String jobType, Pageable pageable) {
        return repositoryPort.search(keyword, jobType, pageable);
    }

    @Override
    public JobDefinitionSummary get(UUID id) {
        return repositoryPort.findSummaryById(id).orElseThrow(() -> new JobDefinitionNotFoundException(id));
    }

    @Override
    public List<JobTypeInfo> jobTypes() {
        return jobActionExecutorPort.jobTypes();
    }

    @Override
    public void delete(UUID id) {
        if (taskRepositoryPort.existsByJobDefinitionId(id)) {
            throw new JobDefinitionInUseException(id);
        }
        repositoryPort.delete(id);
    }
}
