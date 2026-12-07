package com.system.reportjob.presentation.dto.response;

import com.system.reportjob.domain.model.JobTypeInfo;

public record JobTypeResponse(String jobType, String sampleExpression) {
    public static JobTypeResponse from(JobTypeInfo info) {
        return new JobTypeResponse(info.jobType(), info.sampleExpression());
    }
}
