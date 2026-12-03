package com.system.reportjob.infrastructure.scheduler.listeners;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;

import com.system.reportjob.domain.model.ExecutionStatus;
import com.system.reportjob.domain.model.TaskExecutionRecord;
import com.system.reportjob.infrastructure.jobactions.batch.httpbatch.HttpCallFailedException;
import com.system.reportjob.infrastructure.scheduler.RunInstanceId;
import com.system.reportjob.usecase.ports.out.TaskExecutionHistoryRepositoryPort;

/** Kiểm tra listener không cần Docker: id instance theo host và message lỗi lấy từ nguyên nhân gốc. */
class QuartzJobListenerUnitTest {

    private static final Instant NOW = Instant.parse("2026-12-04T01:00:00Z");

    private final TaskExecutionHistoryRepositoryPort history = mock(TaskExecutionHistoryRepositoryPort.class);
    private final QuartzJobListener listener =
            new QuartzJobListener(history, new RunInstanceId("pod-a"), Clock.fixed(NOW, ZoneOffset.UTC));

    private JobExecutionContext context(UUID historyId) throws SchedulerException {
        JobExecutionContext context = mock(JobExecutionContext.class);
        Scheduler scheduler = mock(Scheduler.class);
        when(scheduler.getSchedulerInstanceId()).thenReturn("NON_CLUSTERED");
        when(context.getScheduler()).thenReturn(scheduler);
        JobDataMap data = new JobDataMap();
        data.put("taskId", UUID.randomUUID().toString());
        data.put("taskName", "t");
        when(context.getMergedJobDataMap()).thenReturn(data);
        Trigger trigger = mock(Trigger.class);
        when(trigger.getJobDataMap()).thenReturn(new JobDataMap());
        when(context.getTrigger()).thenReturn(trigger);
        when(context.get(QuartzJobListener.HISTORY_ID_KEY)).thenReturn(historyId);
        return context;
    }

    @Test
    void nonClusteredRunRecordsHostDerivedInstanceId() throws Exception {
        listener.jobToBeExecuted(context(null));

        ArgumentCaptor<TaskExecutionRecord> saved = ArgumentCaptor.forClass(TaskExecutionRecord.class);
        verify(history).save(saved.capture());
        assertThat(saved.getValue().instanceId()).isEqualTo("pod-a");
    }

    @Test
    void failedRunMessageIsRootCauseNotQuartzWrapperText() throws Exception {
        UUID id = UUID.randomUUID();
        // giống JobRunShell: JobExecutionException(SchedulerException("Job threw an unhandled exception.", e))
        JobExecutionException quartzWrapped = new JobExecutionException(new SchedulerException(
                "Job threw an unhandled exception.",
                new IllegalStateException(
                        "HTTP_CALL job action thất bại: x",
                        new HttpCallFailedException("HTTP 500 từ api.example.vn"))));

        listener.jobWasExecuted(context(id), quartzWrapped);

        verify(history)
                .finish(
                        eq(id),
                        eq(ExecutionStatus.FAILED),
                        eq(NOW),
                        eq("HTTP 500 từ api.example.vn"),
                        isNull(),
                        eq(HttpCallFailedException.class.getName()),
                        anyString());
    }

    @Test
    void failedRunWithoutRootMessageFallsBackToSimpleClassName() throws Exception {
        UUID id = UUID.randomUUID();

        listener.jobWasExecuted(
                context(id), new JobExecutionException(new IllegalStateException("bọc", new NullPointerException())));

        verify(history).finish(eq(id), any(), any(), eq("NullPointerException"), any(), any(), any());
    }
}
