package com.system.reportjob.infrastructure.persistence.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.system.reportjob.domain.model.ExecutionStatus;
import com.system.reportjob.domain.model.HistoryQuery;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.domain.model.TaskExecutionRecord;
import com.system.reportjob.domain.model.TriggerSource;
import com.system.reportjob.domain.model.TriggerType;
import com.system.reportjob.infrastructure.persistence.JpaAuditingConfig;
import com.system.reportjob.infrastructure.persistence.entity.JobDefinitionEntity;
import com.system.reportjob.infrastructure.persistence.entity.TaskEntity;
import com.system.reportjob.infrastructure.persistence.repository.JobDefinitionJpaRepository;
import com.system.reportjob.infrastructure.persistence.repository.TaskJpaRepository;
import com.system.reportjob.infrastructure.time.ClockConfig;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Testcontainers
@Import({TaskExecutionHistoryRepositoryAdapter.class, JpaAuditingConfig.class, ClockConfig.class})
class TaskExecutionHistoryRepositoryAdapterTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    TaskExecutionHistoryRepositoryAdapter adapter;

    @Autowired
    TaskJpaRepository taskJpaRepository;

    @Autowired
    JobDefinitionJpaRepository jobDefinitionJpaRepository;

    private UUID persistTask() {
        return persistTask("daily-report");
    }

    private UUID persistTask(String name) {
        JobDefinitionEntity jobDefinition = new JobDefinitionEntity();
        jobDefinition.setId(UUID.randomUUID());
        jobDefinition.setJobType("ECHO");
        jobDefinitionJpaRepository.save(jobDefinition);

        TaskEntity task = new TaskEntity();
        task.setId(UUID.randomUUID());
        task.setName(name);
        task.setTaskGroup("reports");
        task.setJobDefinitionId(jobDefinition.getId());
        task.setTriggerType(TriggerType.SIMPLE);
        task.setIntervalInSeconds(60);
        task.setRepeatCount(0);
        return taskJpaRepository.save(task).getId();
    }

    @Test
    void savesAndSearchesByTaskName() {
        UUID taskId = persistTask();
        TaskExecutionRecord record =
                new TaskExecutionRecord(UUID.randomUUID(), taskId, "daily-report", Instant.now(), Instant.now(), null);

        adapter.save(record);
        PageResult<TaskExecutionRecord> result = adapter.search("daily", PageRequest.of(0, 10));

        assertThat(result.content()).hasSize(1);
        assertThat(result.content().get(0).taskName()).isEqualTo("daily-report");
    }

    @Test
    void generatesIdWhenSavingRecordWithNullId() {
        UUID taskId = persistTask();
        TaskExecutionRecord record =
                new TaskExecutionRecord(null, taskId, "daily-report", Instant.now(), Instant.now(), null);

        TaskExecutionRecord saved = adapter.save(record);

        assertThat(saved.id()).isNotNull();
    }

    private TaskExecutionRecord running(
            UUID taskId, String name, Instant start, TriggerSource source, String instanceId) {
        return new TaskExecutionRecord(
                null,
                taskId,
                name,
                start,
                null,
                ExecutionStatus.RUNNING,
                source,
                null,
                null,
                instanceId,
                null,
                null,
                null,
                null);
    }

    @Test
    void saveRunningThenFinishPersistsAllFields() {
        UUID taskId = persistTask();
        UUID actor = UUID.randomUUID();
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        TaskExecutionRecord saved = adapter.save(new TaskExecutionRecord(
                null,
                taskId,
                "daily-report",
                start,
                null,
                ExecutionStatus.RUNNING,
                TriggerSource.MANUAL,
                actor,
                "req-1",
                "pod-1",
                null,
                null,
                null,
                null));

        Instant end = start.plusSeconds(5);
        adapter.finish(saved.id(), ExecutionStatus.SUCCEEDED, end, "ok", Map.of("httpStatus", 200), null, null);

        TaskExecutionRecord loaded = adapter.findById(saved.id()).orElseThrow();
        assertThat(loaded.status()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(loaded.triggerSource()).isEqualTo(TriggerSource.MANUAL);
        assertThat(loaded.triggeredBy()).isEqualTo(actor);
        assertThat(loaded.requestId()).isEqualTo("req-1");
        assertThat(loaded.instanceId()).isEqualTo("pod-1");
        assertThat(loaded.message()).isEqualTo("ok");
        assertThat(loaded.endTime()).isEqualTo(end);
        assertThat(loaded.resultSummary()).containsEntry("httpStatus", 200);
        assertThat(loaded.durationMs()).isEqualTo(5000L);

        // finish is a no-op once the row is no longer RUNNING
        adapter.finish(saved.id(), ExecutionStatus.FAILED, end, "late", null, "E", "d");
        assertThat(adapter.findById(saved.id()).orElseThrow().status()).isEqualTo(ExecutionStatus.SUCCEEDED);
    }

    @Test
    void searchFiltersByTaskStatusSourceAndRange() {
        UUID a = persistTask("task-a");
        UUID b = persistTask("task-b");
        Instant t0 = Instant.parse("2026-01-01T00:00:00Z");
        adapter.save(new TaskExecutionRecord(
                null,
                a,
                "task-a",
                t0,
                t0,
                ExecutionStatus.SUCCEEDED,
                TriggerSource.SCHEDULED,
                null,
                null,
                null,
                null,
                null,
                null,
                null));
        adapter.save(new TaskExecutionRecord(
                null,
                a,
                "task-a",
                t0.plus(1, ChronoUnit.DAYS),
                t0,
                ExecutionStatus.FAILED,
                TriggerSource.SCHEDULED,
                null,
                null,
                null,
                "x",
                null,
                null,
                null));
        adapter.save(new TaskExecutionRecord(
                null,
                b,
                "task-b",
                t0.plus(2, ChronoUnit.DAYS),
                t0,
                ExecutionStatus.SUCCEEDED,
                TriggerSource.MANUAL,
                null,
                null,
                null,
                null,
                null,
                null,
                null));
        adapter.save(new TaskExecutionRecord(
                null,
                b,
                "task-b",
                t0.plus(3, ChronoUnit.DAYS),
                t0,
                ExecutionStatus.SKIPPED,
                TriggerSource.SCHEDULED,
                null,
                null,
                null,
                null,
                null,
                null,
                null));
        adapter.save(new TaskExecutionRecord(
                null,
                b,
                "task-b",
                t0.plus(4, ChronoUnit.DAYS),
                null,
                ExecutionStatus.RUNNING,
                TriggerSource.MANUAL,
                null,
                null,
                null,
                null,
                null,
                null,
                null));
        PageRequest page = PageRequest.of(0, 10);

        PageResult<TaskExecutionRecord> all =
                adapter.search(new HistoryQuery(null, null, null, null, null, null), page);
        assertThat(all.content()).hasSize(5);
        assertThat(all.content())
                .extracting(TaskExecutionRecord::startTime)
                .isSortedAccordingTo(java.util.Comparator.reverseOrder());

        assertThat(adapter.search(new HistoryQuery(a, null, null, null, null, null), page)
                        .content())
                .hasSize(2);
        assertThat(adapter.search(new HistoryQuery(null, "TASK-B", null, null, null, null), page)
                        .content())
                .hasSize(3);
        assertThat(adapter.search(new HistoryQuery(null, null, ExecutionStatus.FAILED, null, null, null), page)
                        .content())
                .hasSize(1);
        assertThat(adapter.search(new HistoryQuery(null, null, null, TriggerSource.MANUAL, null, null), page)
                        .content())
                .hasSize(2);
        assertThat(adapter.search(
                                new HistoryQuery(
                                        null,
                                        null,
                                        null,
                                        null,
                                        t0.plus(1, ChronoUnit.DAYS),
                                        t0.plus(3, ChronoUnit.DAYS)),
                                page)
                        .content())
                .hasSize(3);
    }

    @Test
    void latestByTaskIdsReturnsNewestPerTask() {
        UUID a = persistTask("task-a");
        UUID b = persistTask("task-b");
        Instant t0 = Instant.parse("2026-01-01T00:00:00Z");
        adapter.save(running(a, "task-a", t0, TriggerSource.SCHEDULED, "p"));
        TaskExecutionRecord newestA =
                adapter.save(running(a, "task-a", t0.plusSeconds(60), TriggerSource.SCHEDULED, "p"));
        TaskExecutionRecord onlyB = adapter.save(running(b, "task-b", t0, TriggerSource.SCHEDULED, "p"));

        Map<UUID, TaskExecutionRecord> latest = adapter.latestByTaskIds(List.of(a, b, UUID.randomUUID()));

        assertThat(latest).hasSize(2);
        assertThat(latest.get(a).id()).isEqualTo(newestA.id());
        assertThat(latest.get(b).id()).isEqualTo(onlyB.id());
        assertThat(adapter.latestByTaskIds(List.of())).isEmpty();
    }

    @Test
    void abandonRunningOnlyTouchesGivenInstance() {
        UUID a = persistTask();
        Instant t0 = Instant.parse("2026-01-01T00:00:00Z");
        TaskExecutionRecord mine = adapter.save(running(a, "daily-report", t0, TriggerSource.SCHEDULED, "pod-1"));
        TaskExecutionRecord other = adapter.save(running(a, "daily-report", t0, TriggerSource.SCHEDULED, "pod-2"));
        Instant at = t0.plusSeconds(100);

        assertThat(adapter.abandonRunning("pod-1", at)).isEqualTo(1);

        TaskExecutionRecord abandoned = adapter.findById(mine.id()).orElseThrow();
        assertThat(abandoned.status()).isEqualTo(ExecutionStatus.ABANDONED);
        assertThat(abandoned.endTime()).isEqualTo(at);
        assertThat(abandoned.message()).isEqualTo("Bị bỏ dở: pod dừng giữa chừng");
        assertThat(adapter.findById(other.id()).orElseThrow().status()).isEqualTo(ExecutionStatus.RUNNING);
    }

    @Test
    void abandonRunningStartedBeforeOnlyTouchesOldRows() {
        UUID a = persistTask();
        Instant t0 = Instant.parse("2026-01-01T00:00:00Z");
        TaskExecutionRecord old = adapter.save(running(a, "daily-report", t0, TriggerSource.SCHEDULED, "pod-1"));
        TaskExecutionRecord fresh =
                adapter.save(running(a, "daily-report", t0.plusSeconds(3600), TriggerSource.SCHEDULED, "pod-1"));
        Instant at = t0.plusSeconds(4000);

        assertThat(adapter.abandonRunningStartedBefore(t0.plusSeconds(1800), at))
                .isEqualTo(1);

        TaskExecutionRecord abandoned = adapter.findById(old.id()).orElseThrow();
        assertThat(abandoned.status()).isEqualTo(ExecutionStatus.ABANDONED);
        assertThat(abandoned.endTime()).isEqualTo(at);
        assertThat(abandoned.message()).isEqualTo("Bị bỏ dở: quá thời gian");
        assertThat(adapter.findById(fresh.id()).orElseThrow().status()).isEqualTo(ExecutionStatus.RUNNING);
    }
}
