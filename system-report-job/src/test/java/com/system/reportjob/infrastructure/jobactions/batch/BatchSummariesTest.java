package com.system.reportjob.infrastructure.jobactions.batch;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.step.StepExecution;

class BatchSummariesTest {

    @Test
    @SuppressWarnings("unchecked")
    void mapsStepCounts() {
        JobExecution execution = new JobExecution(42L, new JobInstance(1L, "job"), new JobParameters());
        execution.setExitStatus(ExitStatus.COMPLETED);
        StepExecution first = new StepExecution("read", execution);
        first.setStatus(BatchStatus.COMPLETED);
        first.setReadCount(10);
        first.setWriteCount(9);
        first.setReadSkipCount(1);
        first.setCommitCount(3);
        first.setRollbackCount(0);
        StepExecution second = new StepExecution("export", execution);
        second.setStatus(BatchStatus.FAILED);
        second.setReadCount(5);
        second.setWriteCount(2);
        second.setWriteSkipCount(2);
        second.setProcessSkipCount(1);
        second.setCommitCount(1);
        second.setRollbackCount(2);
        execution.addStepExecution(first);
        execution.addStepExecution(second);

        Map<String, Object> summary = BatchSummaries.of(execution);

        assertThat(summary).containsEntry("batchJobExecutionId", 42L).containsEntry("exitStatus", "COMPLETED");
        List<Map<String, Object>> steps = (List<Map<String, Object>>) summary.get("steps");
        assertThat(steps).hasSize(2);
        assertThat(steps.get(0))
                .containsEntry("name", "read")
                .containsEntry("status", "COMPLETED")
                .containsEntry("readCount", 10L)
                .containsEntry("writeCount", 9L)
                .containsEntry("skipCount", 1L)
                .containsEntry("commitCount", 3L)
                .containsEntry("rollbackCount", 0L);
        assertThat(steps.get(1))
                .containsEntry("name", "export")
                .containsEntry("status", "FAILED")
                .containsEntry("skipCount", 3L)
                .containsEntry("rollbackCount", 2L);
    }
}
