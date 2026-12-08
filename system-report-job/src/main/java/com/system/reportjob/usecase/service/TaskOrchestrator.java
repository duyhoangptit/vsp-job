package com.system.reportjob.usecase.service;

import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import com.system.reportjob.domain.exception.JobDefinitionNotFoundException;
import com.system.reportjob.domain.exception.TaskNotFoundException;
import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.domain.model.PauseInfo;
import com.system.reportjob.domain.model.ScheduledTask;
import com.system.reportjob.domain.model.TaskDetail;
import com.system.reportjob.domain.model.TaskExecutionRecord;
import com.system.reportjob.domain.model.TaskOverview;
import com.system.reportjob.domain.model.TaskTimezone;
import com.system.reportjob.domain.model.TriggerDefinition;
import com.system.reportjob.domain.model.TriggerState;
import com.system.reportjob.shared.common.ErrorDetails;
import com.system.reportjob.usecase.ports.in.CreateTaskCommand;
import com.system.reportjob.usecase.ports.in.CreateTaskResult;
import com.system.reportjob.usecase.ports.in.SchedulePreview;
import com.system.reportjob.usecase.ports.in.TaskManagementUseCase;
import com.system.reportjob.usecase.ports.in.UpdateTaskCommand;
import com.system.reportjob.usecase.ports.out.JobActionExecutorPort;
import com.system.reportjob.usecase.ports.out.JobDefinitionRepositoryPort;
import com.system.reportjob.usecase.ports.out.SchedulerGatewayPort;
import com.system.reportjob.usecase.ports.out.TaskExecutionHistoryRepositoryPort;
import com.system.reportjob.usecase.ports.out.TaskRepositoryPort;

@Service
public class TaskOrchestrator implements TaskManagementUseCase {

    private static final Logger log = LoggerFactory.getLogger(TaskOrchestrator.class);
    private static final int MAX_PREVIEW_COUNT = 20;

    private final TaskRepositoryPort taskRepositoryPort;
    private final JobDefinitionRepositoryPort jobDefinitionRepositoryPort;
    private final SchedulerGatewayPort schedulerGatewayPort;
    private final TaskExecutionHistoryRepositoryPort taskExecutionHistoryRepositoryPort;
    private final JobActionExecutorPort jobActionExecutorPort;
    private final Clock clock;

    public TaskOrchestrator(
            TaskRepositoryPort taskRepositoryPort,
            JobDefinitionRepositoryPort jobDefinitionRepositoryPort,
            SchedulerGatewayPort schedulerGatewayPort,
            TaskExecutionHistoryRepositoryPort taskExecutionHistoryRepositoryPort,
            JobActionExecutorPort jobActionExecutorPort,
            Clock clock) {
        this.jobActionExecutorPort = jobActionExecutorPort;
        this.taskExecutionHistoryRepositoryPort = taskExecutionHistoryRepositoryPort;
        this.clock = clock;
        this.taskRepositoryPort = taskRepositoryPort;
        this.jobDefinitionRepositoryPort = jobDefinitionRepositoryPort;
        this.schedulerGatewayPort = schedulerGatewayPort;
    }

    @Override
    public CreateTaskResult create(CreateTaskCommand command) {
        // Không đánh dấu @Transactional ở đây: giao dịch JPA nằm trong adapter, còn Quartz ghi riêng sau đó.
        if ((command.jobDefinitionId() == null) == (command.newJobDefinition() == null)) {
            throw new IllegalArgumentException("Cần đúng một trong jobDefinitionId hoặc newJobDefinition");
        }

        // Mọi kiểm tra phía dưới chạy trước khi ghi bất cứ thứ gì.
        JobDefinition newDefinition = null;
        UUID jobDefinitionId = command.jobDefinitionId();
        if (command.newJobDefinition() != null) {
            String expression = JobDefinitionService.normalizeExpression(
                    command.newJobDefinition().expression());
            jobActionExecutorPort.validate(command.newJobDefinition().jobType(), expression);
            newDefinition = new JobDefinition(
                    UUID.randomUUID(),
                    command.newJobDefinition().jobType(),
                    expression,
                    command.newJobDefinition().description());
            jobDefinitionId = newDefinition.id();
        } else {
            UUID existingId = jobDefinitionId;
            jobDefinitionRepositoryPort
                    .findById(existingId)
                    .orElseThrow(() -> new JobDefinitionNotFoundException(existingId));
        }

        ScheduledTask task = new ScheduledTask(
                UUID.randomUUID(),
                command.name(),
                command.group(),
                jobDefinitionId,
                command.trigger(),
                command.calendarName(),
                command.timezoneId(),
                command.priority(),
                command.description());
        requireSchedulable(task);

        ScheduledTask saved = newDefinition == null
                ? taskRepositoryPort.save(task)
                : taskRepositoryPort.saveWithNewDefinition(task, newDefinition);

        if (!command.startNow()) {
            return new CreateTaskResult(saved, false, null);
        }
        try {
            schedulerGatewayPort.scheduleTask(saved);
            return new CreateTaskResult(saved, true, null);
        } catch (RuntimeException e) {
            Throwable root = ErrorDetails.rootCause(e);
            String message = root.getMessage() == null ? root.getClass().getSimpleName() : root.getMessage();
            log.warn("Task {} đã lưu nhưng kích hoạt Quartz lỗi: {}", saved.id(), message, e);
            return new CreateTaskResult(saved, false, message);
        }
    }

    @Override
    public TaskOverview update(UUID taskId, UpdateTaskCommand command) {
        // Không @Transactional (xem create): JPA lưu trước, Quartz ghi riêng trong transaction của adapter.
        ScheduledTask current = requireTask(taskId);
        ScheduledTask updated = new ScheduledTask(
                current.id(),
                command.name(),
                command.group(),
                current.jobDefinitionId(),
                command.trigger(),
                current.calendarName(),
                command.timezoneId(),
                command.priority(),
                command.description());
        requireSchedulable(updated);

        ScheduledTask saved = taskRepositoryPort.save(updated);

        // Chỉ dựng lại trigger khi lịch đổi: dựng lại sẽ reset số lần lặp của SIMPLE, dời mốc CALENDAR_INTERVAL.
        if (!Objects.equals(current.trigger(), saved.trigger())
                || !sameZone(current.timezoneId(), saved.timezoneId())) {
            schedulerGatewayPort.rescheduleTask(saved);
        } else if (!Objects.equals(current.name(), saved.name())) {
            schedulerGatewayPort.renameTask(saved.id(), saved.name());
        }
        return getOverview(taskId);
    }

    /**
     * So múi giờ theo nghĩa, không theo chuỗi: null, "" và "UTC" đều là UTC — form sửa gửi "UTC" cho task cũ lưu
     * null không được coi là đổi lịch. Giá trị cũ không phân giải được (task lưu trước khi có kiểm tra) tính là đổi.
     */
    private static boolean sameZone(String stored, String requested) {
        ZoneId storedZone;
        try {
            storedZone = TaskTimezone.resolve(stored);
        } catch (IllegalArgumentException e) {
            return false;
        }
        return storedZone.normalized().equals(TaskTimezone.resolve(requested).normalized());
    }

    /** Kiểm tra lịch của task trước khi ghi bất cứ thứ gì (dùng chung cho tạo và sửa). */
    private void requireSchedulable(ScheduledTask task) {
        ScheduleRules.requireSupportedTimezone(task.trigger(), task.timezoneId());
        // Bắt cấu hình Quartz không dựng được trigger (vd. cron sai) trước khi ghi; lịch hợp lệ nhưng không bao giờ
        // chạy (cron năm đã qua, SIMPLE hết lần lặp) bị Quartz từ chối khi lên lịch nên cũng chặn ở đây.
        if (schedulerGatewayPort
                .previewFireTimes(task.trigger(), task.timezoneId(), 1)
                .isEmpty()) {
            throw new IllegalArgumentException("Lịch không còn lần chạy nào");
        }
    }

    @Override
    public void start(UUID taskId) {
        schedulerGatewayPort.scheduleTask(requireTask(taskId));
    }

    @Override
    public void pause(UUID taskId, UUID actorId) {
        requireTask(taskId);
        schedulerGatewayPort.pauseTask(taskId);
        taskRepositoryPort.markPaused(taskId, actorId, clock.instant());
    }

    @Override
    public void resume(UUID taskId, UUID actorId) {
        requireTask(taskId);
        schedulerGatewayPort.resumeTask(taskId);
        taskRepositoryPort.clearPaused(taskId);
    }

    @Override
    public void triggerNow(UUID taskId, UUID actorId) {
        requireTask(taskId);
        schedulerGatewayPort.triggerNow(taskId, actorId);
    }

    @Override
    public void delete(UUID taskId) {
        requireTask(taskId);
        schedulerGatewayPort.unscheduleTask(taskId);
        taskRepositoryPort.delete(taskId);
    }

    @Override
    public void startAll() {
        taskRepositoryPort.findAll().forEach(schedulerGatewayPort::scheduleTask);
    }

    @Override
    public PageResult<ScheduledTask> search(String keyword, Pageable pageable) {
        return taskRepositoryPort.search(keyword, pageable);
    }

    @Override
    public TaskDetail getDetail(UUID taskId) {
        ScheduledTask task = requireTask(taskId);
        JobDefinition definition = jobDefinitionRepositoryPort
                .findById(task.jobDefinitionId())
                .orElseThrow(() -> new JobDefinitionNotFoundException(task.jobDefinitionId()));
        return new TaskDetail(task, definition, schedulerGatewayPort.getTriggerState(taskId));
    }

    @Override
    public PageResult<TaskOverview> searchOverview(String keyword, TriggerState state, Pageable pageable) {
        if (state == null) {
            PageResult<ScheduledTask> page = taskRepositoryPort.search(keyword, pageable);
            return new PageResult<>(
                    enrich(page.content()), page.page(), page.size(), page.totalElements(), page.totalPages());
        }
        // Trạng thái nằm ở Quartz, không ở DB: lấy mọi task khớp keyword, lọc rồi cắt trang trong bộ nhớ
        // (số task < vài trăm).
        List<TaskOverview> matching =
                enrich(taskRepositoryPort
                                .search(keyword, Pageable.unpaged(pageable.getSort()))
                                .content())
                        .stream()
                        .filter(o -> o.state() == state)
                        .toList();
        int from = (int) Math.min(pageable.getOffset(), matching.size());
        int to = Math.min(from + pageable.getPageSize(), matching.size());
        int totalPages = (int) Math.ceil(matching.size() / (double) pageable.getPageSize());
        return new PageResult<>(
                matching.subList(from, to),
                pageable.getPageNumber(),
                pageable.getPageSize(),
                matching.size(),
                totalPages);
    }

    @Override
    public TaskOverview getOverview(UUID taskId) {
        return enrich(List.of(requireTask(taskId))).get(0);
    }

    private List<TaskOverview> enrich(List<ScheduledTask> tasks) {
        if (tasks.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = tasks.stream().map(ScheduledTask::id).toList();
        Map<UUID, PauseInfo> pauses = taskRepositoryPort.pauseInfo(ids);
        Map<UUID, TaskExecutionRecord> lastRuns = taskExecutionHistoryRepositoryPort.latestByTaskIds(ids);
        Map<UUID, JobDefinition> definitions = jobDefinitionRepositoryPort.findAllByIds(
                tasks.stream().map(ScheduledTask::jobDefinitionId).distinct().toList());
        return tasks.stream()
                .map(task -> {
                    JobDefinition definition = definitions.get(task.jobDefinitionId());
                    if (definition == null) {
                        throw new JobDefinitionNotFoundException(task.jobDefinitionId());
                    }
                    PauseInfo pause = pauses.get(task.id());
                    return new TaskOverview(
                            task,
                            definition,
                            schedulerGatewayPort.getTriggerState(task.id()),
                            schedulerGatewayPort.getFireTimes(task.id()),
                            pause == null ? null : pause.pausedBy(),
                            pause == null ? null : pause.pausedAt(),
                            lastRuns.get(task.id()));
                })
                .toList();
    }

    private ScheduledTask requireTask(UUID taskId) {
        return taskRepositoryPort.findById(taskId).orElseThrow(() -> new TaskNotFoundException(taskId));
    }

    @Override
    public SchedulePreview previewSchedule(TriggerDefinition trigger, String timezoneId, int count) {
        if (count < 1 || count > MAX_PREVIEW_COUNT) {
            throw new IllegalArgumentException("count phải trong khoảng 1-" + MAX_PREVIEW_COUNT);
        }
        ScheduleRules.requireSupportedTimezone(trigger, timezoneId);
        return new SchedulePreview(
                schedulerGatewayPort.previewFireTimes(trigger, timezoneId, count),
                ScheduleRules.effectiveZone(trigger, timezoneId));
    }
}
