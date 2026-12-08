package com.system.reportjob.infrastructure.scheduler.listeners;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import java.net.ConnectException;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.quartz.Scheduler;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.system.reportjob.domain.model.ExecutionStatus;
import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.JobResult;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.domain.model.ScheduledTask;
import com.system.reportjob.domain.model.TaskExecutionRecord;
import com.system.reportjob.domain.model.TriggerDefinition;
import com.system.reportjob.domain.model.TriggerSource;
import com.system.reportjob.infrastructure.scheduler.AbandonedRunSweeper;
import com.system.reportjob.infrastructure.scheduler.QuartzSchedulerGatewayAdapter;
import com.system.reportjob.infrastructure.scheduler.RunInstanceId;
import com.system.reportjob.usecase.ports.in.ExecuteScheduledJobUseCase;
import com.system.reportjob.usecase.ports.out.JobDefinitionRepositoryPort;
import com.system.reportjob.usecase.ports.out.TaskExecutionHistoryRepositoryPort;
import com.system.reportjob.usecase.ports.out.TaskRepositoryPort;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class QuartzJobListenerTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    QuartzSchedulerGatewayAdapter adapter;

    @Autowired
    TaskExecutionHistoryRepositoryPort historyRepositoryPort;

    @Autowired
    JobDefinitionRepositoryPort jobDefinitionRepositoryPort;

    @Autowired
    TaskRepositoryPort taskRepositoryPort;

    @Autowired
    Scheduler scheduler;

    @Autowired
    AbandonedRunSweeper abandonedRunSweeper;

    @Autowired
    RunInstanceId runInstanceId;

    @MockitoBean
    ExecuteScheduledJobUseCase executeScheduledJobUseCase;

    // task_execution_history.task_id carries a FK to tasks.id (and tasks.job_definition_id carries a
    // FK to job_definitions.id), so the row the listener writes on job completion requires both
    // parent rows to actually exist — mirroring how TaskOrchestrator.create()/start() persist a task
    // before scheduling it. Persisting only an in-memory ScheduledTask and calling scheduleTask()
    // directly (as production code never does) trips those FK constraints.
    private ScheduledTask sample(String name) {
        JobDefinition definition =
                jobDefinitionRepositoryPort.save(new JobDefinition(UUID.randomUUID(), "test-job", null, null));
        ScheduledTask task = new ScheduledTask(
                UUID.randomUUID(), name, "test", definition.id(), new TriggerDefinition.Simple(1, 0), "UTC", 1, null);
        return taskRepositoryPort.save(task);
    }

    @Test
    void recordsSuccessfulExecution() {
        ScheduledTask task = sample("listener-success");
        when(executeScheduledJobUseCase.execute(task.id())).thenReturn(JobResult.succeeded(Map.of()));

        adapter.scheduleTask(task);

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            PageResult<TaskExecutionRecord> result = historyRepositoryPort.search(task.name(), PageRequest.of(0, 10));
            assertThat(result.content()).hasSize(1);
            assertThat(result.content().get(0).exceptionMessage()).isNull();
            assertThat(result.content().get(0).startTime()).isNotNull();
            assertThat(result.content().get(0).endTime()).isNotNull();
        });
    }

    @Test
    void recordsFailedExecutionWithExceptionMessage() {
        ScheduledTask task = sample("listener-failure");
        doThrow(new RuntimeException("boom")).when(executeScheduledJobUseCase).execute(task.id());

        adapter.scheduleTask(task);

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            PageResult<TaskExecutionRecord> result = historyRepositoryPort.search(task.name(), PageRequest.of(0, 10));
            assertThat(result.content()).hasSize(1);
            assertThat(result.content().get(0).exceptionMessage()).contains("boom");
        });
    }

    @Test
    void setsARequestIdInMdcForTheDurationOfTheJob() {
        ScheduledTask task = sample("listener-request-id");
        AtomicReference<String> requestIdSeenDuringExecution = new AtomicReference<>();
        doAnswer(invocation -> {
                    requestIdSeenDuringExecution.set(MDC.get("traceId"));
                    return null;
                })
                .when(executeScheduledJobUseCase)
                .execute(task.id());

        adapter.scheduleTask(task);

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(requestIdSeenDuringExecution.get())
                .isNotNull());
    }

    @Test
    void eachExecutionGetsItsOwnRequestId() {
        ScheduledTask taskA = sample("listener-request-id-a");
        ScheduledTask taskB = sample("listener-request-id-b");
        AtomicReference<String> requestIdA = new AtomicReference<>();
        AtomicReference<String> requestIdB = new AtomicReference<>();
        doAnswer(invocation -> {
                    requestIdA.set(MDC.get("traceId"));
                    return null;
                })
                .when(executeScheduledJobUseCase)
                .execute(taskA.id());
        doAnswer(invocation -> {
                    requestIdB.set(MDC.get("traceId"));
                    return null;
                })
                .when(executeScheduledJobUseCase)
                .execute(taskB.id());

        adapter.scheduleTask(taskA);
        adapter.scheduleTask(taskB);

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            assertThat(requestIdA.get()).isNotNull();
            assertThat(requestIdB.get()).isNotNull();
        });
        assertThat(requestIdA.get()).isNotEqualTo(requestIdB.get());
    }

    private TaskExecutionRecord onlyRecordOf(ScheduledTask task) {
        PageResult<TaskExecutionRecord> result = historyRepositoryPort.search(task.name(), PageRequest.of(0, 10));
        assertThat(result.content()).hasSize(1);
        return result.content().get(0);
    }

    @Test
    void scheduledRunRecordsRunningThenSucceededWithSummary() throws Exception {
        ScheduledTask task = sample("listener-lifecycle");
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
                    started.countDown();
                    release.await(10, TimeUnit.SECONDS);
                    return JobResult.succeeded(Map.of("statusCode", 200));
                })
                .when(executeScheduledJobUseCase)
                .execute(task.id());

        adapter.scheduleTask(task);
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        TaskExecutionRecord running = onlyRecordOf(task);
        assertThat(running.status()).isEqualTo(ExecutionStatus.RUNNING);
        assertThat(running.endTime()).isNull();
        assertThat(running.triggerSource()).isEqualTo(TriggerSource.SCHEDULED);
        assertThat(running.triggeredBy()).isNull();
        assertThat(running.requestId()).isNotNull();
        // test chạy non-clustered: Quartz trả "NON_CLUSTERED" cho mọi process -> ghi id theo host
        assertThat(scheduler.getSchedulerInstanceId()).isEqualTo("NON_CLUSTERED");
        assertThat(running.instanceId()).isEqualTo(runInstanceId.resolve(scheduler));
        assertThat(running.instanceId()).isNotEqualTo("NON_CLUSTERED");
        assertThat(running.taskId()).isEqualTo(task.id());

        release.countDown();

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            TaskExecutionRecord finished = onlyRecordOf(task);
            assertThat(finished.id()).isEqualTo(running.id());
            assertThat(finished.status()).isEqualTo(ExecutionStatus.SUCCEEDED);
            assertThat(finished.endTime()).isNotNull();
            assertThat(finished.resultSummary()).containsEntry("statusCode", 200);
            assertThat(finished.errorType()).isNull();
            assertThat(finished.requestId()).isEqualTo(running.requestId());
        });
    }

    @Test
    void manualRunReusesTheTraceIdOfTheTriggeringRequest() {
        ScheduledTask task = sample("listener-inherit-trace");
        when(executeScheduledJobUseCase.execute(task.id())).thenReturn(JobResult.succeeded(Map.of()));
        adapter.scheduleTask(task);
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(onlyRecordOf(task).status()).isEqualTo(ExecutionStatus.SUCCEEDED));

        String traceId = "0af7651916cd43dd8448eb211c80319c";
        MDC.put("traceId", traceId);
        try {
            adapter.triggerNow(task.id(), UUID.randomUUID());
        } finally {
            MDC.remove("traceId");
        }

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            PageResult<TaskExecutionRecord> result = historyRepositoryPort.search(task.name(), PageRequest.of(0, 10));
            assertThat(result.content())
                    .anySatisfy(r -> {
                        assertThat(r.triggerSource()).isEqualTo(TriggerSource.MANUAL);
                        assertThat(r.requestId()).isEqualTo(traceId);
                    })
                    .anySatisfy(r -> {
                        assertThat(r.triggerSource()).isEqualTo(TriggerSource.SCHEDULED);
                        assertThat(r.requestId()).matches("[0-9a-f]{32}").isNotEqualTo(traceId);
                    });
        });
    }

    @Test
    void manualRunRecordsSourceAndActor() {
        ScheduledTask task = sample("listener-manual");
        UUID actorId = UUID.randomUUID();
        when(executeScheduledJobUseCase.execute(task.id())).thenReturn(JobResult.succeeded(Map.of()));
        adapter.scheduleTask(task);
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(onlyRecordOf(task).status()).isEqualTo(ExecutionStatus.SUCCEEDED));

        adapter.triggerNow(task.id(), actorId);

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            PageResult<TaskExecutionRecord> result = historyRepositoryPort.search(task.name(), PageRequest.of(0, 10));
            assertThat(result.content()).anySatisfy(r -> {
                assertThat(r.triggerSource()).isEqualTo(TriggerSource.MANUAL);
                assertThat(r.triggeredBy()).isEqualTo(actorId);
                assertThat(r.status()).isEqualTo(ExecutionStatus.SUCCEEDED);
            });
        });
    }

    @Test
    void failedRunRecordsErrorTypeAndDetail() {
        ScheduledTask task = sample("listener-failed-detail");
        doThrow(new IllegalStateException("gọi API thất bại", new ConnectException("Connection refused")))
                .when(executeScheduledJobUseCase)
                .execute(task.id());

        adapter.scheduleTask(task);

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            TaskExecutionRecord record = onlyRecordOf(task);
            assertThat(record.status()).isEqualTo(ExecutionStatus.FAILED);
            assertThat(record.endTime()).isNotNull();
            assertThat(record.errorType()).isEqualTo("java.net.ConnectException");
            assertThat(record.errorDetail()).contains("ConnectException");
            // message là của nguyên nhân gốc, không phải câu bọc "Job threw an unhandled exception" của Quartz
            assertThat(record.message()).isEqualTo("Connection refused");
        });
    }

    @Test
    void failedRunWithoutRootMessageRecordsRootExceptionSimpleName() {
        ScheduledTask task = sample("listener-failed-null-message");
        doThrow(new IllegalStateException("bọc ngoài", new NullPointerException()))
                .when(executeScheduledJobUseCase)
                .execute(task.id());

        adapter.scheduleTask(task);

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            TaskExecutionRecord record = onlyRecordOf(task);
            assertThat(record.status()).isEqualTo(ExecutionStatus.FAILED);
            assertThat(record.message()).isEqualTo("NullPointerException");
        });
    }

    @Test
    void skippedResultRecordsSkipped() {
        ScheduledTask task = sample("listener-skipped");
        when(executeScheduledJobUseCase.execute(task.id())).thenReturn(JobResult.skipped("Không có file mới"));

        adapter.scheduleTask(task);

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            TaskExecutionRecord record = onlyRecordOf(task);
            assertThat(record.status()).isEqualTo(ExecutionStatus.SKIPPED);
            assertThat(record.message()).isEqualTo("Không có file mới");
            assertThat(record.endTime()).isNotNull();
        });
    }

    @Test
    void startupSweeperIsRegisteredOnTheRealScheduler() throws Exception {
        // Quét lúc khởi động chạy trong SchedulerListener.schedulerStarting(), tức trước khi Quartz bắn
        // trigger đầu tiên (thứ tự thật được chứng minh ở AbandonedRunSweeperTest với scheduler thật).
        assertThat(scheduler.getListenerManager().getSchedulerListeners()).contains(abandonedRunSweeper);
    }
}
