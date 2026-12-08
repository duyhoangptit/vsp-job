package com.system.reportjob.presentation.dto.response;

import java.util.UUID;

import com.system.reportjob.domain.model.JobDefinitionSummary;

public record JobDefinitionListItemResponse(
        UUID id, String jobType, String description, String expression, long taskCount) {
    /** {@code expression} chỉ trả về khi người gọi có quyền quản lý job definition. */
    public static JobDefinitionListItemResponse from(JobDefinitionSummary summary, boolean canSeeExpression) {
        var d = summary.definition();
        return new JobDefinitionListItemResponse(
                d.id(), d.jobType(), d.description(), canSeeExpression ? d.expression() : null, summary.taskCount());
    }
}
