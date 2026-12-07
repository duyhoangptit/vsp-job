package com.system.reportjob.infrastructure.jobactions;

import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.JobResult;

public interface JobAction {
    String jobType();

    default boolean matches(String jobType) {
        return jobType().equals(jobType);
    }

    /** JSON mẫu cho expression của job type này; chỉ dùng giá trị giả, không chứa token/URL thật. */
    default String sampleExpression() {
        return "{}";
    }

    JobResult execute(JobDefinition definition);
}
