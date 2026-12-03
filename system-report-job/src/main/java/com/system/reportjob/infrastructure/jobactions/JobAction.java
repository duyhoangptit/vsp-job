package com.system.reportjob.infrastructure.jobactions;

import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.JobResult;

public interface JobAction {
    boolean matches(String jobType);

    JobResult execute(JobDefinition definition);
}
