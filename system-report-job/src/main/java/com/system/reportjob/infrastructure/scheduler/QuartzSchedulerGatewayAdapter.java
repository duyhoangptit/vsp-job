package com.system.reportjob.infrastructure.scheduler;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.quartz.JobBuilder;
import org.quartz.JobDataMap;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerKey;
import org.quartz.TriggerUtils;
import org.quartz.spi.OperableTrigger;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.system.reportjob.domain.exception.TaskNotScheduledException;
import com.system.reportjob.domain.model.FireTimes;
import com.system.reportjob.domain.model.ScheduledTask;
import com.system.reportjob.domain.model.TriggerDefinition;
import com.system.reportjob.domain.model.TriggerSource;
import com.system.reportjob.domain.model.TriggerState;
import com.system.reportjob.shared.common.logging.TraceIdFilter;
import com.system.reportjob.usecase.ports.out.SchedulerGatewayPort;

/**
 * Mọi thao tác ghi vào Quartz chạy trong transaction Spring: JobStore là {@code LocalDataSourceJobStore}
 * (JobStoreCMT), nên khoá hàng {@code QRTZ_LOCKS} chỉ được giữ tới lúc commit khi có transaction bao ngoài.
 * Gọi ngoài transaction thì connection autocommit nhả khoá ngay, và một lần bắn trigger chạy song song
 * có thể ghi đè PAUSED về WAITING (lệnh tạm dừng bị mất).
 */
@Component
public class QuartzSchedulerGatewayAdapter implements SchedulerGatewayPort {

    private final Scheduler scheduler;
    private final QuartzTriggerFactory triggerFactory;

    public QuartzSchedulerGatewayAdapter(Scheduler scheduler, QuartzTriggerFactory triggerFactory) {
        this.scheduler = scheduler;
        this.triggerFactory = triggerFactory;
    }

    @Override
    @Transactional
    public void scheduleTask(ScheduledTask task) {
        Trigger trigger = triggerFactory.build(task);
        try {
            scheduler.scheduleJob(jobDetail(task.id(), task.name()), Set.of(trigger), true);
        } catch (SchedulerException e) {
            throw new IllegalStateException("Không thể lên lịch task " + task.id(), e);
        }
    }

    @Override
    @Transactional
    public void rescheduleTask(ScheduledTask task) {
        TriggerState before = getTriggerState(task.id());
        if (before == TriggerState.NONE) {
            return;
        }
        TriggerKey triggerKey = QuartzIdentifiers.triggerKey(task.id());
        try {
            scheduler.addJob(jobDetail(task.id(), task.name()), true);
            scheduler.rescheduleJob(triggerKey, triggerFactory.build(task));
            if (before == TriggerState.PAUSED) {
                // Cùng transaction (khoá TRIGGER_ACCESS giữ tới commit): scheduler không thể bắt trigger mới
                // ở trạng thái WAITING trước khi lệnh pause có hiệu lực.
                scheduler.pauseTrigger(triggerKey);
            }
        } catch (SchedulerException e) {
            throw new IllegalStateException("Không thể dựng lại lịch task " + task.id(), e);
        }
    }

    @Override
    @Transactional
    public void renameTask(UUID taskId, String name) {
        if (getTriggerState(taskId) == TriggerState.NONE) {
            return;
        }
        try {
            // addJob(replace=true) chỉ ghi lại JobDetail; trigger (mốc fire, số lần đã lặp, trạng thái) giữ nguyên.
            scheduler.addJob(jobDetail(taskId, name), true);
        } catch (SchedulerException e) {
            throw new IllegalStateException("Không thể đổi tên task " + taskId, e);
        }
    }

    private static JobDetail jobDetail(UUID taskId, String taskName) {
        return JobBuilder.newJob(ScheduledJobExecutor.class)
                .withIdentity(QuartzIdentifiers.jobKey(taskId))
                .usingJobData("taskId", taskId.toString())
                .usingJobData("taskName", taskName)
                .storeDurably()
                .build();
    }

    @Override
    @Transactional
    public void unscheduleTask(UUID taskId) {
        try {
            scheduler.deleteJob(QuartzIdentifiers.jobKey(taskId));
        } catch (SchedulerException e) {
            throw new IllegalStateException("Không thể huỷ lịch task " + taskId, e);
        }
    }

    @Override
    @Transactional
    public void pauseTask(UUID taskId) {
        try {
            scheduler.pauseJob(QuartzIdentifiers.jobKey(taskId));
        } catch (SchedulerException e) {
            throw new IllegalStateException("Không thể tạm dừng task " + taskId, e);
        }
    }

    @Override
    @Transactional
    public void resumeTask(UUID taskId) {
        try {
            scheduler.resumeJob(QuartzIdentifiers.jobKey(taskId));
        } catch (SchedulerException e) {
            throw new IllegalStateException("Không thể tiếp tục task " + taskId, e);
        }
    }

    @Override
    @Transactional
    public void triggerNow(UUID taskId, UUID actorId) {
        JobKey jobKey = QuartzIdentifiers.jobKey(taskId);
        // Dữ liệu gắn vào trigger một lần (không vào JobDetail) để chỉ lần chạy này mang nguồn MANUAL
        JobDataMap triggerData = new JobDataMap();
        triggerData.put(JobDataKeys.TRIGGER_SOURCE, TriggerSource.MANUAL.name());
        if (actorId != null) {
            triggerData.put(JobDataKeys.TRIGGERED_BY, actorId.toString());
        }
        String traceId = TraceIdFilter.current();
        if (traceId != null) {
            triggerData.put(JobDataKeys.TRACE_ID, traceId);
        }
        try {
            if (!scheduler.checkExists(jobKey)) {
                throw new TaskNotScheduledException(taskId);
            }
            scheduler.triggerJob(jobKey, triggerData);
        } catch (SchedulerException e) {
            throw new IllegalStateException("Không thể trigger ngay task " + taskId, e);
        }
    }

    @Override
    public TriggerState getTriggerState(UUID taskId) {
        try {
            JobKey jobKey = QuartzIdentifiers.jobKey(taskId);
            if (!scheduler.checkExists(jobKey)) {
                return TriggerState.NONE;
            }
            for (Trigger trigger : scheduler.getTriggersOfJob(jobKey)) {
                return mapState(scheduler.getTriggerState(trigger.getKey()));
            }
            return TriggerState.NONE;
        } catch (SchedulerException e) {
            throw new IllegalStateException("Không thể lấy trạng thái task " + taskId, e);
        }
    }

    @Override
    public FireTimes getFireTimes(UUID taskId) {
        try {
            JobKey jobKey = QuartzIdentifiers.jobKey(taskId);
            if (!scheduler.checkExists(jobKey)) {
                return FireTimes.none();
            }
            for (Trigger trigger : scheduler.getTriggersOfJob(jobKey)) {
                return new FireTimes(toInstant(trigger.getPreviousFireTime()), toInstant(trigger.getNextFireTime()));
            }
            return FireTimes.none();
        } catch (SchedulerException e) {
            throw new IllegalStateException("Không thể lấy giờ chạy của task " + taskId, e);
        }
    }

    @Override
    public List<Instant> previewFireTimes(TriggerDefinition trigger, String timezoneId, int count) {
        OperableTrigger preview;
        try {
            preview = (OperableTrigger) triggerFactory.buildFor(TriggerKey.triggerKey("preview"), trigger, timezoneId);
        } catch (ScheduleExhaustedException e) {
            return List.of();
        }
        return TriggerUtils.computeFireTimes(preview, null, count).stream()
                .map(Date::toInstant)
                .toList();
    }

    private static Instant toInstant(Date date) {
        return date == null ? null : date.toInstant();
    }

    private TriggerState mapState(Trigger.TriggerState state) {
        return switch (state) {
            case NORMAL -> TriggerState.NORMAL;
            case PAUSED -> TriggerState.PAUSED;
            case COMPLETE -> TriggerState.COMPLETE;
            case ERROR -> TriggerState.ERROR;
            case BLOCKED -> TriggerState.BLOCKED;
            case NONE -> TriggerState.NONE;
        };
    }
}
