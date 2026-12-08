package com.system.reportjob.infrastructure.jobactions;

import java.util.Comparator;
import java.util.List;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.system.reportjob.domain.exception.BusinessException;
import com.system.reportjob.domain.exception.ErrorCode;
import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.JobResult;
import com.system.reportjob.domain.model.JobTypeInfo;
import com.system.reportjob.usecase.ports.out.JobActionExecutorPort;

@Component
public class JobActionRegistry implements JobActionExecutorPort {

    private final List<JobAction> actions;
    private final ObjectMapper objectMapper;

    public JobActionRegistry(List<JobAction> actions, ObjectMapper objectMapper) {
        this.actions = actions;
        this.objectMapper = objectMapper;
    }

    @Override
    public JobResult execute(JobDefinition definition) {
        return actions.stream()
                .filter(action -> action.matches(definition.jobType()))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.VALIDATION_ERROR, definition.jobType()))
                .execute(definition);
    }

    @Override
    public void validate(String jobType, String expression) {
        if (actions.stream().noneMatch(action -> action.matches(jobType))) {
            throw new BusinessException(ErrorCode.JOB_TYPE_UNKNOWN, jobType);
        }
        if (expression != null) {
            try {
                objectMapper.readTree(expression);
            } catch (JsonProcessingException e) {
                // IllegalArgumentException → 400 với đúng thông điệp này (mẫu i18n của VALIDATION_ERROR nói về
                // jobType).
                throw new IllegalArgumentException("expression không phải JSON hợp lệ");
            }
        }
    }

    @Override
    public List<JobTypeInfo> jobTypes() {
        return actions.stream()
                .map(action -> new JobTypeInfo(action.jobType(), action.sampleExpression()))
                .sorted(Comparator.comparing(JobTypeInfo::jobType))
                .toList();
    }
}
