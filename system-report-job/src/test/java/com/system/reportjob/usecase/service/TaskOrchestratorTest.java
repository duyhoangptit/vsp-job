package com.system.reportjob.usecase.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import com.system.reportjob.domain.exception.BusinessException;
import com.system.reportjob.domain.exception.ErrorCode;
import com.system.reportjob.domain.exception.JobDefinitionNotFoundException;
import com.system.reportjob.domain.exception.TaskNotFoundException;
import com.system.reportjob.domain.model.*;
import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.domain.model.ScheduledTask;
import com.system.reportjob.domain.model.TaskDetail;
import com.system.reportjob.domain.model.TriggerDefinition;
import com.system.reportjob.domain.model.TriggerState;
import com.system.reportjob.usecase.ports.in.CreateJobDefinitionCommand;
import com.system.reportjob.usecase.ports.in.CreateTaskCommand;
import com.system.reportjob.usecase.ports.in.CreateTaskResult;
import com.system.reportjob.usecase.ports.in.UpdateTaskCommand;
import com.system.reportjob.usecase.ports.out.JobActionExecutorPort;
import com.system.reportjob.usecase.ports.out.JobDefinitionRepositoryPort;
import com.system.reportjob.usecase.ports.out.SchedulerGatewayPort;
import com.system.reportjob.usecase.ports.out.TaskExecutionHistoryRepositoryPort;
import com.system.reportjob.usecase.ports.out.TaskRepositoryPort;

class TaskOrchestratorTest {

    private TaskRepositoryPort taskRepositoryPort;
    private JobDefinitionRepositoryPort jobDefinitionRepositoryPort;
    private SchedulerGatewayPort schedulerGatewayPort;
    private TaskExecutionHistoryRepositoryPort historyPort;
    private JobActionExecutorPort jobActionExecutorPort;
    private static final Instant NOW = Instant.parse("2026-12-03T10:00:00Z");
    private TaskOrchestrator orchestrator;

    @BeforeEach
    void setUp() {
        taskRepositoryPort = mock(TaskRepositoryPort.class);
        jobDefinitionRepositoryPort = mock(JobDefinitionRepositoryPort.class);
        schedulerGatewayPort = mock(SchedulerGatewayPort.class);
        historyPort = mock(TaskExecutionHistoryRepositoryPort.class);
        jobActionExecutorPort = mock(JobActionExecutorPort.class);
        orchestrator = new TaskOrchestrator(
                taskRepositoryPort,
                jobDefinitionRepositoryPort,
                schedulerGatewayPort,
                historyPort,
                jobActionExecutorPort,
                Clock.fixed(NOW, ZoneOffset.UTC));
        // Lịch hợp lệ mặc định còn ít nhất một lần chạy.
        when(schedulerGatewayPort.previewFireTimes(any(), any(), anyInt())).thenReturn(List.of(NOW));
    }

    private JobDefinition sampleJobDefinition(UUID id) {
        return new JobDefinition(id, "ECHO", "{}", "sample");
    }

    private ScheduledTask sampleTask(UUID id, UUID jobDefinitionId) {
        return new ScheduledTask(
                id,
                "daily-report",
                "reports",
                jobDefinitionId,
                new TriggerDefinition.Cron("0 0 1 * * ?"),
                "UTC",
                5,
                null);
    }

    @Test
    void createSavesTaskWhenJobDefinitionExists() {
        UUID jobDefinitionId = UUID.randomUUID();
        when(jobDefinitionRepositoryPort.findById(jobDefinitionId))
                .thenReturn(Optional.of(sampleJobDefinition(jobDefinitionId)));
        when(taskRepositoryPort.save(any(ScheduledTask.class))).thenAnswer(inv -> inv.getArgument(0));

        CreateTaskCommand command = new CreateTaskCommand(
                "daily-report", "reports", jobDefinitionId, new TriggerDefinition.Cron("0 0 1 * * ?"), "UTC", 5, null);

        ScheduledTask result = orchestrator.create(command).task();

        assertThat(result.name()).isEqualTo("daily-report");
        verify(taskRepositoryPort).save(any(ScheduledTask.class));
    }

    private CreateTaskCommand newDefCommand(String timezone, TriggerDefinition trigger, boolean startNow) {
        return new CreateTaskCommand(
                "daily-report",
                "reports",
                null,
                trigger,
                null,
                timezone,
                5,
                null,
                new CreateJobDefinitionCommand("ECHO", "{}", "d"),
                startNow);
    }

    private CreateTaskCommand cmdWithStartNow() {
        return newDefCommand("UTC", new TriggerDefinition.Cron("0 0 1 * * ?"), true);
    }

    @Test
    void createWithNewDefinitionAndStartNowSchedules() {
        when(taskRepositoryPort.saveWithNewDefinition(any(), any())).thenAnswer(inv -> inv.getArgument(0));

        CreateTaskResult result = orchestrator.create(cmdWithStartNow());

        assertThat(result.scheduled()).isTrue();
        assertThat(result.scheduleError()).isNull();
        verify(jobActionExecutorPort).validate("ECHO", "{}");
        verify(taskRepositoryPort).saveWithNewDefinition(any(ScheduledTask.class), any(JobDefinition.class));
        verify(taskRepositoryPort, never()).save(any());
        verify(schedulerGatewayPort).scheduleTask(result.task());
    }

    @Test
    void createWithNewDefinitionWithoutStartNowDoesNotSchedule() {
        when(taskRepositoryPort.saveWithNewDefinition(any(), any())).thenAnswer(inv -> inv.getArgument(0));

        CreateTaskResult result =
                orchestrator.create(newDefCommand("UTC", new TriggerDefinition.Cron("0 0 1 * * ?"), false));

        assertThat(result.scheduled()).isFalse();
        verify(schedulerGatewayPort, never()).scheduleTask(any());
    }

    @Test
    void createWithUnknownJobTypeWritesNothing() {
        doThrow(new BusinessException(ErrorCode.JOB_TYPE_UNKNOWN, "ECHO"))
                .when(jobActionExecutorPort)
                .validate(any(), any());

        assertThatThrownBy(() -> orchestrator.create(cmdWithStartNow())).isInstanceOf(BusinessException.class);

        verifyNoInteractions(taskRepositoryPort);
        verify(schedulerGatewayPort, never()).scheduleTask(any());
    }

    @Test
    void createWithBadTimezoneWritesNothing() {
        assertThatThrownBy(() -> orchestrator.create(
                        newDefCommand("GMT+7 Ha Noi", new TriggerDefinition.Cron("0 0 1 * * ?"), true)))
                .isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(taskRepositoryPort);
        verify(schedulerGatewayPort, never()).scheduleTask(any());
    }

    @Test
    void createWithInvalidQuartzConfigWritesNothing() {
        when(schedulerGatewayPort.previewFireTimes(any(), any(), anyInt()))
                .thenThrow(new IllegalArgumentException("bad quartz config"));

        assertThatThrownBy(() -> orchestrator.create(cmdWithStartNow())).isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(taskRepositoryPort);
        verify(schedulerGatewayPort, never()).scheduleTask(any());
    }

    @Test
    void createWithScheduleThatNeverFiresWritesNothing() {
        when(schedulerGatewayPort.previewFireTimes(any(), any(), anyInt())).thenReturn(List.of());

        assertThatThrownBy(() ->
                        orchestrator.create(newDefCommand("UTC", new TriggerDefinition.Cron("0 0 8 1 1 ? 2020"), true)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Lịch không còn lần chạy nào");

        verifyNoInteractions(taskRepositoryPort);
        verify(schedulerGatewayPort, never()).scheduleTask(any());
    }

    @Test
    void createDailyIntervalInOtherTimezoneWritesNothing() {
        java.util.TimeZone original = java.util.TimeZone.getDefault();
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
            CreateTaskCommand command = newDefCommand(
                    "Asia/Ho_Chi_Minh",
                    new TriggerDefinition.DailyTimeInterval(
                            java.time.LocalTime.of(8, 0), java.time.LocalTime.of(17, 0), 30),
                    true);

            assertThatThrownBy(() -> orchestrator.create(command)).isInstanceOf(IllegalArgumentException.class);

            verifyNoInteractions(taskRepositoryPort);
            verify(schedulerGatewayPort, never()).scheduleTask(any());
        } finally {
            java.util.TimeZone.setDefault(original);
        }
    }

    @Test
    void createKeepsTaskWhenSchedulingFails() {
        when(taskRepositoryPort.saveWithNewDefinition(any(), any())).thenAnswer(inv -> inv.getArgument(0));
        doThrow(new IllegalStateException("x", new org.quartz.SchedulerException("db down")))
                .when(schedulerGatewayPort)
                .scheduleTask(any());

        CreateTaskResult r = orchestrator.create(cmdWithStartNow());

        assertThat(r.scheduled()).isFalse();
        assertThat(r.scheduleError()).isEqualTo("db down");
        assertThat(r.task()).isNotNull();
        verify(taskRepositoryPort).saveWithNewDefinition(any(), any());
    }

    @Test
    void createKeepsExistingDefinitionTaskWhenSchedulingFails() {
        UUID defId = UUID.randomUUID();
        when(jobDefinitionRepositoryPort.findById(defId)).thenReturn(Optional.of(sampleJobDefinition(defId)));
        when(taskRepositoryPort.save(any())).thenAnswer(inv -> inv.getArgument(0));
        doThrow(new IllegalStateException("x", new org.quartz.SchedulerException("db down")))
                .when(schedulerGatewayPort)
                .scheduleTask(any());

        CreateTaskResult r = orchestrator.create(new CreateTaskCommand(
                "n", "g", defId, new TriggerDefinition.Cron("0 0 1 * * ?"), null, "UTC", 5, null, null, true));

        assertThat(r.scheduled()).isFalse();
        verify(taskRepositoryPort).save(any());
    }

    @Test
    void createRejectsBothOrNeitherDefinition() {
        UUID defId = UUID.randomUUID();
        CreateTaskCommand both = new CreateTaskCommand(
                "n",
                "g",
                defId,
                new TriggerDefinition.Cron("0 0 1 * * ?"),
                null,
                "UTC",
                5,
                null,
                new CreateJobDefinitionCommand("ECHO", "{}", null),
                false);
        CreateTaskCommand neither = new CreateTaskCommand(
                "n", "g", null, new TriggerDefinition.Cron("0 0 1 * * ?"), null, "UTC", 5, null, null, false);

        assertThatThrownBy(() -> orchestrator.create(both))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Cần đúng một trong jobDefinitionId hoặc newJobDefinition");
        assertThatThrownBy(() -> orchestrator.create(neither))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Cần đúng một trong jobDefinitionId hoặc newJobDefinition");
        verifyNoInteractions(taskRepositoryPort);
    }

    @Test
    void createThrowsWhenJobDefinitionMissing() {
        UUID jobDefinitionId = UUID.randomUUID();
        when(jobDefinitionRepositoryPort.findById(jobDefinitionId)).thenReturn(Optional.empty());

        CreateTaskCommand command = new CreateTaskCommand(
                "daily-report", "reports", jobDefinitionId, new TriggerDefinition.Cron("0 0 1 * * ?"), "UTC", 5, null);

        assertThatThrownBy(() -> orchestrator.create(command)).isInstanceOf(JobDefinitionNotFoundException.class);
        verifyNoInteractions(taskRepositoryPort);
    }

    @Test
    void startSchedulesTaskViaGateway() {
        UUID taskId = UUID.randomUUID();
        ScheduledTask task = sampleTask(taskId, UUID.randomUUID());
        when(taskRepositoryPort.findById(taskId)).thenReturn(Optional.of(task));

        orchestrator.start(taskId);

        verify(schedulerGatewayPort).scheduleTask(task);
    }

    @Test
    void startThrowsWhenTaskMissing() {
        UUID taskId = UUID.randomUUID();
        when(taskRepositoryPort.findById(taskId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> orchestrator.start(taskId)).isInstanceOf(TaskNotFoundException.class);
        verifyNoInteractions(schedulerGatewayPort);
    }

    @Test
    void pauseDelegatesToGatewayAfterExistenceCheck() {
        UUID taskId = UUID.randomUUID();
        when(taskRepositoryPort.findById(taskId)).thenReturn(Optional.of(sampleTask(taskId, UUID.randomUUID())));

        orchestrator.pause(taskId, UUID.randomUUID());

        verify(schedulerGatewayPort).pauseTask(taskId);
    }

    @Test
    void resumeDelegatesToGatewayAfterExistenceCheck() {
        UUID taskId = UUID.randomUUID();
        when(taskRepositoryPort.findById(taskId)).thenReturn(Optional.of(sampleTask(taskId, UUID.randomUUID())));

        orchestrator.resume(taskId, UUID.randomUUID());

        verify(schedulerGatewayPort).resumeTask(taskId);
    }

    @Test
    void triggerNowPassesActor() {
        UUID taskId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        when(taskRepositoryPort.findById(taskId)).thenReturn(Optional.of(sampleTask(taskId, UUID.randomUUID())));

        orchestrator.triggerNow(taskId, actorId);

        verify(schedulerGatewayPort).triggerNow(taskId, actorId);
    }

    @Test
    void triggerNowThrowsWhenTaskMissing() {
        UUID taskId = UUID.randomUUID();
        when(taskRepositoryPort.findById(taskId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> orchestrator.triggerNow(taskId, UUID.randomUUID()))
                .isInstanceOf(TaskNotFoundException.class);
        verifyNoInteractions(schedulerGatewayPort);
    }

    @Test
    void deleteUnschedulesThenRemovesFromRepository() {
        UUID taskId = UUID.randomUUID();
        when(taskRepositoryPort.findById(taskId)).thenReturn(Optional.of(sampleTask(taskId, UUID.randomUUID())));

        orchestrator.delete(taskId);

        var inOrder = inOrder(schedulerGatewayPort, taskRepositoryPort);
        inOrder.verify(schedulerGatewayPort).unscheduleTask(taskId);
        inOrder.verify(taskRepositoryPort).delete(taskId);
    }

    @Test
    void startAllSchedulesEveryTask() {
        ScheduledTask t1 = sampleTask(UUID.randomUUID(), UUID.randomUUID());
        ScheduledTask t2 = sampleTask(UUID.randomUUID(), UUID.randomUUID());
        when(taskRepositoryPort.findAll()).thenReturn(List.of(t1, t2));

        orchestrator.startAll();

        verify(schedulerGatewayPort).scheduleTask(t1);
        verify(schedulerGatewayPort).scheduleTask(t2);
    }

    @Test
    void searchDelegatesToRepositoryPort() {
        PageResult<ScheduledTask> expected = new PageResult<>(List.of(), 0, 20, 0, 0);
        when(taskRepositoryPort.search("report", PageRequest.of(0, 20))).thenReturn(expected);

        PageResult<ScheduledTask> result = orchestrator.search("report", PageRequest.of(0, 20));

        assertThat(result).isSameAs(expected);
    }

    @Test
    void getDetailCombinesTaskJobDefinitionAndTriggerState() {
        UUID taskId = UUID.randomUUID();
        UUID jobDefinitionId = UUID.randomUUID();
        ScheduledTask task = sampleTask(taskId, jobDefinitionId);
        JobDefinition definition = sampleJobDefinition(jobDefinitionId);
        when(taskRepositoryPort.findById(taskId)).thenReturn(Optional.of(task));
        when(jobDefinitionRepositoryPort.findById(jobDefinitionId)).thenReturn(Optional.of(definition));
        when(schedulerGatewayPort.getTriggerState(taskId)).thenReturn(TriggerState.NORMAL);

        TaskDetail detail = orchestrator.getDetail(taskId);

        assertThat(detail.task()).isEqualTo(task);
        assertThat(detail.jobDefinition()).isEqualTo(definition);
        assertThat(detail.state()).isEqualTo(TriggerState.NORMAL);
    }

    @Test
    void pauseRecordsActorAndResumeClearsIt() {
        UUID taskId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        when(taskRepositoryPort.findById(taskId)).thenReturn(Optional.of(sampleTask(taskId, UUID.randomUUID())));

        orchestrator.pause(taskId, actorId);
        orchestrator.resume(taskId, actorId);

        var inOrder = inOrder(schedulerGatewayPort, taskRepositoryPort);
        inOrder.verify(schedulerGatewayPort).pauseTask(taskId);
        inOrder.verify(taskRepositoryPort).markPaused(taskId, actorId, NOW);
        inOrder.verify(schedulerGatewayPort).resumeTask(taskId);
        inOrder.verify(taskRepositoryPort).clearPaused(taskId);
    }

    @Test
    void searchOverviewCombinesStateFireTimesAndLastRun() {
        UUID taskId = UUID.randomUUID();
        UUID jobDefinitionId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        ScheduledTask task = sampleTask(taskId, jobDefinitionId);
        JobDefinition definition = sampleJobDefinition(jobDefinitionId);
        FireTimes fireTimes = new FireTimes(NOW.minusSeconds(60), NOW.plusSeconds(60));
        TaskExecutionRecord lastRun =
                new TaskExecutionRecord(UUID.randomUUID(), taskId, "daily-report", NOW, NOW, "boom");
        when(taskRepositoryPort.search("rep", PageRequest.of(0, 20)))
                .thenReturn(new PageResult<>(List.of(task), 0, 20, 1, 1));
        when(jobDefinitionRepositoryPort.findAllByIds(any())).thenReturn(Map.of(jobDefinitionId, definition));
        when(schedulerGatewayPort.getTriggerState(taskId)).thenReturn(TriggerState.PAUSED);
        when(schedulerGatewayPort.getFireTimes(taskId)).thenReturn(fireTimes);
        when(taskRepositoryPort.pauseInfo(any())).thenReturn(Map.of(taskId, new PauseInfo(actorId, NOW)));
        when(historyPort.latestByTaskIds(any())).thenReturn(Map.of(taskId, lastRun));

        PageResult<TaskOverview> result = orchestrator.searchOverview("rep", null, PageRequest.of(0, 20));

        assertThat(result.totalElements()).isEqualTo(1);
        TaskOverview row = result.content().get(0);
        assertThat(row.task()).isEqualTo(task);
        assertThat(row.definition()).isEqualTo(definition);
        assertThat(row.state()).isEqualTo(TriggerState.PAUSED);
        assertThat(row.fireTimes()).isEqualTo(fireTimes);
        assertThat(row.pausedBy()).isEqualTo(actorId);
        assertThat(row.pausedAt()).isEqualTo(NOW);
        assertThat(row.lastRun()).isEqualTo(lastRun);
    }

    @Test
    void searchOverviewFiltersByStateAcrossPages() {
        UUID jobDefinitionId = UUID.randomUUID();
        List<ScheduledTask> tasks = new java.util.ArrayList<>();
        Map<UUID, TriggerState> states = new HashMap<>();
        for (int i = 0; i < 25; i++) {
            ScheduledTask t = sampleTask(UUID.randomUUID(), jobDefinitionId);
            tasks.add(t);
            states.put(t.id(), (i == 2 || i == 13 || i == 24) ? TriggerState.PAUSED : TriggerState.NORMAL);
        }
        when(taskRepositoryPort.search(any(), any(Pageable.class))).thenReturn(new PageResult<>(tasks, 0, 25, 25, 1));
        when(jobDefinitionRepositoryPort.findAllByIds(any()))
                .thenReturn(Map.of(jobDefinitionId, sampleJobDefinition(jobDefinitionId)));
        states.forEach(
                (id, st) -> when(schedulerGatewayPort.getTriggerState(id)).thenReturn(st));
        when(schedulerGatewayPort.getFireTimes(any())).thenReturn(FireTimes.none());
        when(taskRepositoryPort.pauseInfo(any())).thenReturn(Map.of());
        when(historyPort.latestByTaskIds(any())).thenReturn(Map.of());

        PageResult<TaskOverview> result = orchestrator.searchOverview(null, TriggerState.PAUSED, PageRequest.of(0, 10));

        assertThat(result.content()).hasSize(3);
        assertThat(result.totalElements()).isEqualTo(3);
        assertThat(result.totalPages()).isEqualTo(1);
        assertThat(result.content()).allMatch(o -> o.state() == TriggerState.PAUSED);
        verify(jobDefinitionRepositoryPort).findAllByIds(List.of(jobDefinitionId));
        verify(jobDefinitionRepositoryPort, never()).findById(any());
    }

    @Test
    void overviewOfUnscheduledTaskHasNoneStateAndNullTimes() {
        UUID taskId = UUID.randomUUID();
        UUID jobDefinitionId = UUID.randomUUID();
        when(taskRepositoryPort.findById(taskId)).thenReturn(Optional.of(sampleTask(taskId, jobDefinitionId)));
        when(jobDefinitionRepositoryPort.findAllByIds(any()))
                .thenReturn(Map.of(jobDefinitionId, sampleJobDefinition(jobDefinitionId)));
        when(schedulerGatewayPort.getTriggerState(taskId)).thenReturn(TriggerState.NONE);
        when(schedulerGatewayPort.getFireTimes(taskId)).thenReturn(FireTimes.none());
        when(taskRepositoryPort.pauseInfo(any())).thenReturn(Map.of());
        when(historyPort.latestByTaskIds(any())).thenReturn(Map.of());

        TaskOverview overview = orchestrator.getOverview(taskId);

        assertThat(overview.state()).isEqualTo(TriggerState.NONE);
        assertThat(overview.fireTimes().previous()).isNull();
        assertThat(overview.fireTimes().next()).isNull();
        assertThat(overview.pausedBy()).isNull();
        assertThat(overview.lastRun()).isNull();
    }

    @Test
    void previewScheduleDelegatesToGatewayAndReportsRequestedZone() {
        var trigger = new TriggerDefinition.Cron("0 0 8 ? * MON");
        List<Instant> times = List.of(Instant.parse("2026-12-07T01:00:00Z"));
        when(schedulerGatewayPort.previewFireTimes(trigger, "Asia/Ho_Chi_Minh", 1))
                .thenReturn(times);

        var preview = orchestrator.previewSchedule(trigger, "Asia/Ho_Chi_Minh", 1);

        assertThat(preview.fireTimes()).isEqualTo(times);
        assertThat(preview.effectiveZone()).isEqualTo(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));
    }

    @Test
    void previewScheduleDefaultsToUtcWhenTimezoneBlank() {
        var trigger = new TriggerDefinition.Simple(60, -1);
        when(schedulerGatewayPort.previewFireTimes(trigger, null, 3)).thenReturn(List.of());

        assertThat(orchestrator.previewSchedule(trigger, null, 3).effectiveZone())
                .isEqualTo(ZoneOffset.UTC);
    }

    @Test
    void previewScheduleRejectsCountOutsideOneToTwenty() {
        var trigger = new TriggerDefinition.Simple(60, -1);

        assertThatThrownBy(() -> orchestrator.previewSchedule(trigger, null, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> orchestrator.previewSchedule(trigger, null, 21))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(schedulerGatewayPort);
    }

    @Test
    void previewScheduleRejectsUnknownTimezone() {
        assertThatThrownBy(() -> orchestrator.previewSchedule(new TriggerDefinition.Simple(60, -1), "Nowhere/Land", 3))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("timezoneId");
    }

    @Test
    void previewScheduleRejectsDailyIntervalInOtherServerTimezone() {
        var daily =
                new TriggerDefinition.DailyTimeInterval(java.time.LocalTime.of(8, 0), java.time.LocalTime.of(9, 0), 30);
        java.util.TimeZone original = java.util.TimeZone.getDefault();
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Ho_Chi_Minh"));

            assertThatThrownBy(() -> orchestrator.previewSchedule(daily, "America/New_York", 3))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("múi giờ server (Asia/Ho_Chi_Minh)");
            when(schedulerGatewayPort.previewFireTimes(daily, "Asia/Ho_Chi_Minh", 3))
                    .thenReturn(List.of());
            var preview = orchestrator.previewSchedule(daily, "Asia/Ho_Chi_Minh", 3);
            assertThat(preview.effectiveZone()).isEqualTo(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));
        } finally {
            java.util.TimeZone.setDefault(original);
        }
    }

    private ScheduledTask existingTask(UUID id, UUID defId) {
        return new ScheduledTask(
                id,
                "daily-report",
                "reports",
                defId,
                new TriggerDefinition.Cron("0 0 1 * * ?"),
                "bankHolidays",
                "UTC",
                5,
                "desc");
    }

    private UpdateTaskCommand updateOf(ScheduledTask t) {
        return new UpdateTaskCommand(t.name(), t.group(), t.trigger(), t.timezoneId(), t.priority(), t.description());
    }

    private ScheduledTask stubExisting(UUID taskId) {
        return stubExisting(existingTask(taskId, UUID.randomUUID()));
    }

    private ScheduledTask stubExisting(ScheduledTask existing) {
        UUID taskId = existing.id();
        UUID defId = existing.jobDefinitionId();
        // Hành xử như repository: findById trả bản đã lưu gần nhất.
        java.util.concurrent.atomic.AtomicReference<ScheduledTask> stored =
                new java.util.concurrent.atomic.AtomicReference<>(existing);
        when(taskRepositoryPort.findById(taskId)).thenAnswer(inv -> Optional.of(stored.get()));
        when(taskRepositoryPort.save(any())).thenAnswer(inv -> {
            stored.set(inv.getArgument(0));
            return stored.get();
        });
        when(jobDefinitionRepositoryPort.findAllByIds(any())).thenReturn(Map.of(defId, sampleJobDefinition(defId)));
        when(schedulerGatewayPort.getTriggerState(taskId)).thenReturn(TriggerState.NORMAL);
        when(schedulerGatewayPort.getFireTimes(taskId)).thenReturn(FireTimes.none());
        when(taskRepositoryPort.pauseInfo(any())).thenReturn(Map.of());
        when(historyPort.latestByTaskIds(any())).thenReturn(Map.of());
        return existing;
    }

    @Test
    void updateWithOnlyNameChangeDoesNotReschedule() {
        UUID taskId = UUID.randomUUID();
        ScheduledTask existing = stubExisting(taskId);
        UpdateTaskCommand cmd = new UpdateTaskCommand(
                "renamed", existing.group(), existing.trigger(), existing.timezoneId(), 5, existing.description());

        TaskOverview result = orchestrator.update(taskId, cmd);

        assertThat(result.task().name()).isEqualTo("renamed");
        verify(schedulerGatewayPort).renameTask(taskId, "renamed");
        verify(schedulerGatewayPort, never()).rescheduleTask(any());
    }

    @Test
    void updateWithScheduleChangeReschedules() {
        UUID taskId = UUID.randomUUID();
        ScheduledTask existing = stubExisting(taskId);
        UpdateTaskCommand cmd = new UpdateTaskCommand(
                "renamed",
                existing.group(),
                new TriggerDefinition.Cron("0 30 9 * * ?"),
                existing.timezoneId(),
                5,
                existing.description());

        orchestrator.update(taskId, cmd);

        var inOrder = inOrder(taskRepositoryPort, schedulerGatewayPort);
        inOrder.verify(taskRepositoryPort).save(any());
        inOrder.verify(schedulerGatewayPort)
                .rescheduleTask(argThat(t -> t.trigger().equals(new TriggerDefinition.Cron("0 30 9 * * ?"))
                        && t.name().equals("renamed")));
        verify(schedulerGatewayPort, never()).renameTask(any(), any());
    }

    @Test
    void updateWithTimezoneChangeReschedules() {
        UUID taskId = UUID.randomUUID();
        ScheduledTask existing = stubExisting(taskId);
        UpdateTaskCommand cmd = new UpdateTaskCommand(
                existing.name(), existing.group(), existing.trigger(), "Asia/Ho_Chi_Minh", 5, existing.description());

        orchestrator.update(taskId, cmd);

        verify(schedulerGatewayPort).rescheduleTask(argThat(t -> "Asia/Ho_Chi_Minh".equals(t.timezoneId())));
    }

    @Test
    void updateWithOnlyDescriptionTouchesNoQuartz() {
        UUID taskId = UUID.randomUUID();
        ScheduledTask existing = stubExisting(taskId);
        UpdateTaskCommand cmd = new UpdateTaskCommand(
                existing.name(), "other-group", existing.trigger(), existing.timezoneId(), 9, "new description");

        orchestrator.update(taskId, cmd);

        verify(taskRepositoryPort).save(argThat(t -> "new description".equals(t.description())));
        verify(schedulerGatewayPort, never()).rescheduleTask(any());
        verify(schedulerGatewayPort, never()).renameTask(any(), any());
        verify(schedulerGatewayPort, never()).scheduleTask(any());
        verify(schedulerGatewayPort, never()).pauseTask(any());
        verify(schedulerGatewayPort, never()).resumeTask(any());
    }

    @Test
    void updateKeepsJobDefinitionAndCalendar() {
        UUID taskId = UUID.randomUUID();
        ScheduledTask existing = stubExisting(taskId);

        orchestrator.update(
                taskId, new UpdateTaskCommand("renamed", "g2", new TriggerDefinition.Simple(60, -1), "UTC", 1, null));

        verify(taskRepositoryPort)
                .save(argThat(t -> t.id().equals(taskId)
                        && t.jobDefinitionId().equals(existing.jobDefinitionId())
                        && "bankHolidays".equals(t.calendarName())));
    }

    @Test
    void updateOfMissingTaskThrowsNotFound() {
        UUID taskId = UUID.randomUUID();
        when(taskRepositoryPort.findById(taskId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> orchestrator.update(taskId, updateOf(existingTask(taskId, UUID.randomUUID()))))
                .isInstanceOf(TaskNotFoundException.class);
        verify(taskRepositoryPort, never()).save(any());
        verifyNoInteractions(schedulerGatewayPort);
    }

    @Test
    void updateWithInvalidQuartzConfigWritesNothing() {
        UUID taskId = UUID.randomUUID();
        stubExisting(taskId);
        when(schedulerGatewayPort.previewFireTimes(any(), any(), anyInt()))
                .thenThrow(new IllegalArgumentException("bad quartz config"));

        assertThatThrownBy(() -> orchestrator.update(
                        taskId,
                        new UpdateTaskCommand("n", "g", new TriggerDefinition.Cron("0 30 9 * * ?"), "UTC", 5, null)))
                .isInstanceOf(IllegalArgumentException.class);

        verify(taskRepositoryPort, never()).save(any());
        verify(schedulerGatewayPort, never()).rescheduleTask(any());
    }

    @Test
    void updateWithScheduleThatNeverFiresWritesNothing() {
        UUID taskId = UUID.randomUUID();
        stubExisting(taskId);
        when(schedulerGatewayPort.previewFireTimes(any(), any(), anyInt())).thenReturn(List.of());

        assertThatThrownBy(() -> orchestrator.update(
                        taskId,
                        new UpdateTaskCommand(
                                "n", "g", new TriggerDefinition.Cron("0 0 8 1 1 ? 2020"), "UTC", 5, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Lịch không còn lần chạy nào");

        verify(taskRepositoryPort, never()).save(any());
        verify(schedulerGatewayPort, never()).rescheduleTask(any());
    }

    @Test
    void updateWithBadTimezoneWritesNothing() {
        UUID taskId = UUID.randomUUID();
        ScheduledTask existing = stubExisting(taskId);

        assertThatThrownBy(() -> orchestrator.update(
                        taskId, new UpdateTaskCommand("n", "g", existing.trigger(), "GMT+7 Ha Noi", 5, null)))
                .isInstanceOf(IllegalArgumentException.class);

        verify(taskRepositoryPort, never()).save(any());
        verify(schedulerGatewayPort, never()).rescheduleTask(any());
    }

    @Test
    void updateDailyIntervalInOtherTimezoneWritesNothing() {
        UUID taskId = UUID.randomUUID();
        stubExisting(taskId);
        java.util.TimeZone original = java.util.TimeZone.getDefault();
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
            UpdateTaskCommand cmd = new UpdateTaskCommand(
                    "n",
                    "g",
                    new TriggerDefinition.DailyTimeInterval(
                            java.time.LocalTime.of(8, 0), java.time.LocalTime.of(17, 0), 30),
                    "Asia/Ho_Chi_Minh",
                    5,
                    null);

            assertThatThrownBy(() -> orchestrator.update(taskId, cmd)).isInstanceOf(IllegalArgumentException.class);

            verify(taskRepositoryPort, never()).save(any());
            verify(schedulerGatewayPort, never()).rescheduleTask(any());
        } finally {
            java.util.TimeZone.setDefault(original);
        }
    }

    private ScheduledTask existingWithTimezone(UUID taskId, String timezoneId) {
        return new ScheduledTask(
                taskId,
                "daily-report",
                "reports",
                UUID.randomUUID(),
                new TriggerDefinition.Simple(60, 10),
                "bankHolidays",
                timezoneId,
                5,
                "desc");
    }

    // Form sửa gửi "UTC" cho task cũ lưu null: cùng múi giờ, không được dựng lại trigger (reset số lần lặp).
    @Test
    void updateWithNullToUtcTimezoneDoesNotReschedule() {
        UUID taskId = UUID.randomUUID();
        ScheduledTask existing = stubExisting(existingWithTimezone(taskId, null));

        orchestrator.update(
                taskId,
                new UpdateTaskCommand(
                        existing.name(), existing.group(), existing.trigger(), "UTC", 5, existing.description()));

        verify(schedulerGatewayPort, never()).rescheduleTask(any());
        verify(schedulerGatewayPort, never()).renameTask(any(), any());
        verify(taskRepositoryPort).save(argThat(t -> "UTC".equals(t.timezoneId())));
    }

    // Task cũ lưu timezoneId sai (trước khi có kiểm tra): sửa sang múi giờ hợp lệ phải dựng lại lịch, không ném lỗi.
    @Test
    void updateFromUnresolvableStoredTimezoneCountsAsChanged() {
        UUID taskId = UUID.randomUUID();
        ScheduledTask existing = stubExisting(existingWithTimezone(taskId, "Not/AZone"));

        orchestrator.update(
                taskId,
                new UpdateTaskCommand(
                        existing.name(), existing.group(), existing.trigger(), "UTC", 5, existing.description()));

        verify(schedulerGatewayPort).rescheduleTask(argThat(t -> "UTC".equals(t.timezoneId())));
    }

    @Test
    void updateWithBlankToNullTimezoneDoesNotReschedule() {
        UUID taskId = UUID.randomUUID();
        ScheduledTask existing = stubExisting(existingWithTimezone(taskId, ""));

        orchestrator.update(
                taskId,
                new UpdateTaskCommand(
                        existing.name(), existing.group(), existing.trigger(), null, 5, existing.description()));

        verify(schedulerGatewayPort, never()).rescheduleTask(any());
        verify(schedulerGatewayPort, never()).renameTask(any(), any());
    }
}
