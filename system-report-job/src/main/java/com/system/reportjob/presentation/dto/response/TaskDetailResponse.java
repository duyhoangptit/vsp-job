package com.system.reportjob.presentation.dto.response;

import com.system.reportjob.domain.model.TaskOverview;

public record TaskDetailResponse(TaskOverviewResponse task, JobDefinitionResponse jobDefinition, String triggerState) {

    /** {@code expression} của job definition chỉ trả khi người gọi có quyền quản lý definition. */
    public static TaskDetailResponse from(TaskOverview overview, boolean includeExpression) {
        JobDefinitionResponse definition = JobDefinitionResponse.from(overview.definition());
        if (!includeExpression) {
            definition =
                    new JobDefinitionResponse(definition.id(), definition.jobType(), null, definition.description());
        }
        return new TaskDetailResponse(
                TaskOverviewResponse.from(overview),
                definition,
                overview.state().name());
    }
}
