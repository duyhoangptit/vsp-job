package com.system.reportjob.infrastructure.jobactions.batch;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.step.StepExecution;

public final class BatchSummaries {

    private BatchSummaries() {}

    public static Map<String, Object> of(JobExecution execution) {
        List<Map<String, Object>> steps = new ArrayList<>();
        for (StepExecution step : execution.getStepExecutions()) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("name", step.getStepName());
            s.put("status", String.valueOf(step.getStatus()));
            s.put("readCount", step.getReadCount());
            s.put("writeCount", step.getWriteCount());
            s.put("skipCount", step.getSkipCount());
            s.put("commitCount", step.getCommitCount());
            s.put("rollbackCount", step.getRollbackCount());
            steps.add(s);
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("batchJobExecutionId", execution.getId());
        summary.put("exitStatus", execution.getExitStatus().getExitCode());
        summary.put("steps", steps);
        return summary;
    }
}
