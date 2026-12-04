package com.system.reportjob.usecase.ports.in;

import java.util.UUID;

import com.system.reportjob.domain.model.JobResult;

public interface ExecuteScheduledJobUseCase {
    JobResult execute(UUID taskId);
}
