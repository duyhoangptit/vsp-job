package com.system.reportjob.infrastructure.scheduler.listeners;

import java.time.Clock;
import java.util.UUID;

import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.quartz.JobListener;
import org.quartz.SchedulerException;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

import com.system.reportjob.domain.model.ExecutionStatus;
import com.system.reportjob.domain.model.JobResult;
import com.system.reportjob.domain.model.TaskExecutionRecord;
import com.system.reportjob.domain.model.TriggerSource;
import com.system.reportjob.infrastructure.scheduler.JobDataKeys;
import com.system.reportjob.infrastructure.scheduler.RunInstanceId;
import com.system.reportjob.shared.common.ErrorDetails;
import com.system.reportjob.shared.common.logging.TraceIdFilter;
import com.system.reportjob.usecase.ports.out.TaskExecutionHistoryRepositoryPort;

import lombok.extern.slf4j.Slf4j;

/**
 * Wraps every Quartz job firing — the single place a trace id is minted and put in MDC
 * ({@code traceId}, the same key {@link TraceIdFilter} uses for HTTP requests) so the whole execution flow (orchestrator, job action, and anything it hands off to the
 * virtual-thread {@code jobActionTaskExecutor}, see {@code MdcTaskDecorator}) can be traced
 * through one log correlation ID. A manual run ("chạy ngay") reuses the trace id of the API request that
 * triggered it ({@link JobDataKeys#TRACE_ID}). The id is also stored as the history row's {@code requestId}. Cleared unconditionally afterwards since Quartz worker threads
 * are pooled and reused for the next job firing.
 *
 * <p>Also records the run lifecycle: a {@code RUNNING} history row when the job starts, completed
 * as {@code SUCCEEDED}/{@code SKIPPED}/{@code FAILED} when it finishes. History failures are only
 * logged — they must never fail or block the job itself.
 */
@Slf4j
@Component
public class QuartzJobListener implements JobListener {

    static final String HISTORY_ID_KEY = "historyId";
    static final int ERROR_DETAIL_MAX_BYTES = 16 * 1024;

    private final TaskExecutionHistoryRepositoryPort historyRepositoryPort;
    private final RunInstanceId runInstanceId;
    private final Clock clock;

    public QuartzJobListener(
            TaskExecutionHistoryRepositoryPort historyRepositoryPort, RunInstanceId runInstanceId, Clock clock) {
        this.historyRepositoryPort = historyRepositoryPort;
        this.runInstanceId = runInstanceId;
        this.clock = clock;
    }

    @Override
    public String getName() {
        return "systemReportJobListener";
    }

    @Override
    public void jobToBeExecuted(JobExecutionContext context) {
        JobDataMap triggerData = context.getTrigger().getJobDataMap();
        String requestId = traceId(triggerData);
        MDC.put(TraceIdFilter.MDC_KEY, requestId);
        try {
            JobDataMap jobData = context.getMergedJobDataMap();
            UUID id = UUID.randomUUID();
            historyRepositoryPort.save(new TaskExecutionRecord(
                    id,
                    UUID.fromString(jobData.getString("taskId")),
                    jobData.getString("taskName"),
                    clock.instant(),
                    null,
                    ExecutionStatus.RUNNING,
                    triggerSource(triggerData),
                    triggeredBy(triggerData),
                    requestId,
                    instanceId(context),
                    null,
                    null,
                    null,
                    null));
            context.put(HISTORY_ID_KEY, id);
        } catch (RuntimeException e) {
            log.error(
                    "Không ghi được dòng RUNNING cho job {}",
                    context.getJobDetail().getKey(),
                    e);
        }
    }

    @Override
    public void jobExecutionVetoed(JobExecutionContext context) {
        // no history to record — the job never actually ran
        MDC.remove(TraceIdFilter.MDC_KEY);
    }

    @Override
    public void jobWasExecuted(JobExecutionContext context, JobExecutionException jobException) {
        try {
            UUID id = (UUID) context.get(HISTORY_ID_KEY);
            if (id == null) {
                log.warn(
                        "Không có dòng RUNNING để hoàn tất lịch sử job {} (lỗi ghi đã log lúc bắt đầu)",
                        context.getJobDetail().getKey());
                return;
            }
            if (jobException == null) {
                JobResult result = context.getResult() instanceof JobResult r ? r : null;
                boolean skipped = result != null && result.outcome() == JobResult.Outcome.SKIPPED;
                historyRepositoryPort.finish(
                        id,
                        skipped ? ExecutionStatus.SKIPPED : ExecutionStatus.SUCCEEDED,
                        clock.instant(),
                        result == null ? null : result.message(),
                        result == null ? null : result.summary(),
                        null,
                        null);
            } else {
                // jobException.getMessage() luôn là câu bọc của Quartz ("Job threw an unhandled
                // exception...") -> dùng message của nguyên nhân gốc, rỗng thì lấy tên lớp.
                Throwable root = ErrorDetails.rootCause(jobException);
                String message = root.getMessage() == null ? root.getClass().getSimpleName() : root.getMessage();
                historyRepositoryPort.finish(
                        id,
                        ExecutionStatus.FAILED,
                        clock.instant(),
                        message,
                        null,
                        root.getClass().getName(),
                        ErrorDetails.stackTrace(jobException, ERROR_DETAIL_MAX_BYTES));
            }
        } catch (RuntimeException e) {
            log.error(
                    "Không hoàn tất được lịch sử chạy job {}",
                    context.getJobDetail().getKey(),
                    e);
        } finally {
            MDC.remove(TraceIdFilter.MDC_KEY);
        }
    }

    private static String traceId(JobDataMap triggerData) {
        String inherited = triggerData.getString(JobDataKeys.TRACE_ID);
        return inherited != null && !inherited.isBlank() ? inherited : TraceIdFilter.newTraceId();
    }

    private static TriggerSource triggerSource(JobDataMap triggerData) {
        String value = triggerData.getString(JobDataKeys.TRIGGER_SOURCE);
        return value == null ? TriggerSource.SCHEDULED : TriggerSource.valueOf(value);
    }

    private static UUID triggeredBy(JobDataMap triggerData) {
        String value = triggerData.getString(JobDataKeys.TRIGGERED_BY);
        return value == null ? null : UUID.fromString(value);
    }

    private String instanceId(JobExecutionContext context) {
        try {
            return runInstanceId.resolve(context.getScheduler());
        } catch (SchedulerException e) {
            throw new IllegalStateException("Không lấy được instance id của scheduler", e);
        }
    }
}
