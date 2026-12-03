package com.system.reportjob.usecase.ports.out;

import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.JobResult;

public interface JobActionExecutorPort {
    JobResult execute(JobDefinition definition);
}
