package com.system.reportjob.usecase.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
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

import com.system.reportjob.domain.exception.JobDefinitionNotFoundException;
import com.system.reportjob.domain.exception.TaskNotFoundException;
import com.system.reportjob.domain.model.*;
import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.domain.model.ScheduledTask;
import com.system.reportjob.domain.model.TaskDetail;
import com.system.reportjob.domain.model.TriggerDefinition;
import com.system.reportjob.domain.model.TriggerState;
import com.system.reportjob.usecase.ports.in.CreateTaskCommand;
import com.system.reportjob.usecase.ports.out.JobDefinitionRepositoryPort;
import com.system.reportjob.usecase.ports.out.SchedulerGatewayPort;
import com.system.reportjob.usecase.ports.out.TaskExecutionHistoryRepositoryPort;
import com.system.reportjob.usecase.ports.out.TaskRepositoryPort;

class TaskOrchestratorTest {

    private TaskRepositoryPort taskRepositoryPort;
    private JobDefinitionRepositoryPort jobDefinitionRepositoryPort;
    private SchedulerGatewayPort schedulerGatewayPort;
    private TaskExecutionHistoryRepositoryPort historyPort;
    private static final Instant NOW = Instant.parse("2026-12-03T10:00:00Z");
    private TaskOrchestrator orchestrator;

    @BeforeEach
    void setUp() {
        taskRepositoryPort = mock(TaskRepositoryPort.class);
        jobDefinitionRepositoryPort = mock(JobDefinitionRepositoryPort.class);
        schedulerGatewayPort = mock(SchedulerGatewayPort.class);
        historyPort = mock(TaskExecutionHistoryRepositoryPort.class);
        orchestrator = new TaskOrchestrator(
                taskRepositoryPort,
                jobDefinitionRepositoryPort,
                schedulerGatewayPort,
                historyPort,
                Clock.fixed(NOW, ZoneOffset.UTC));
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

        ScheduledTask result = orchestrator.create(command);

        assertThat(result.name()).isEqualTo("daily-report");
        verify(taskRepositoryPort).save(any(ScheduledTask.class));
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
}
