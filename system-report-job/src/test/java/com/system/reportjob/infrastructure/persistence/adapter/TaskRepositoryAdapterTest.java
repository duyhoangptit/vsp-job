package com.system.reportjob.infrastructure.persistence.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.domain.model.PauseInfo;
import com.system.reportjob.domain.model.ScheduledTask;
import com.system.reportjob.domain.model.TriggerDefinition;
import com.system.reportjob.infrastructure.persistence.JpaAuditingConfig;
import com.system.reportjob.infrastructure.persistence.entity.JobDefinitionEntity;
import com.system.reportjob.infrastructure.persistence.repository.JobDefinitionJpaRepository;
import com.system.reportjob.infrastructure.time.ClockConfig;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Testcontainers
@Import({TaskRepositoryAdapter.class, JpaAuditingConfig.class, ClockConfig.class})
class TaskRepositoryAdapterTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    TaskRepositoryAdapter adapter;

    @Autowired
    EntityManager entityManager;

    @Autowired
    JobDefinitionJpaRepository jobDefinitionJpaRepository;

    // tasks.job_definition_id carries a FK to job_definitions(id) (see V3__create_tasks.sql), so
    // every sample task must point at a JobDefinitionEntity that actually exists in the DB.
    private ScheduledTask sample(TriggerDefinition trigger) {
        JobDefinitionEntity jobDefinition = new JobDefinitionEntity();
        jobDefinition.setId(UUID.randomUUID());
        jobDefinition.setJobType("HTTP_CALL");
        jobDefinition.setExpression("{}");
        jobDefinitionJpaRepository.save(jobDefinition);

        return new ScheduledTask(
                UUID.randomUUID(), "daily-report", "reports", jobDefinition.getId(), trigger, "UTC", 5, "desc");
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void saveWithNewDefinitionRollsBackDefinitionWhenTaskFails() {
        UUID definitionId = UUID.randomUUID();
        // group null vi phạm NOT NULL của cột task_group (domain không kiểm group)
        ScheduledTask badTask = new ScheduledTask(
                UUID.randomUUID(), "t", null, definitionId, new TriggerDefinition.Cron("0 0 1 * * ?"), "UTC", 5, null);

        assertThatThrownBy(() ->
                        adapter.saveWithNewDefinition(badTask, new JobDefinition(definitionId, "HTTP_CALL", "{}", "d")))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(jobDefinitionJpaRepository.findById(definitionId)).isEmpty();
    }

    @Test
    void saveWithNewDefinitionPersistsBoth() {
        UUID definitionId = UUID.randomUUID();
        ScheduledTask task = new ScheduledTask(
                UUID.randomUUID(), "t", "g", definitionId, new TriggerDefinition.Cron("0 0 1 * * ?"), "UTC", 5, null);

        adapter.saveWithNewDefinition(task, new JobDefinition(definitionId, "HTTP_CALL", "{}", "d"));

        assertThat(jobDefinitionJpaRepository.findById(definitionId)).isPresent();
        assertThat(adapter.findById(task.id())).contains(task);
    }

    @Test
    void roundTripsACronTriggerTask() {
        ScheduledTask saved = adapter.save(sample(new TriggerDefinition.Cron("0 0 1 * * ?")));

        assertThat(adapter.findById(saved.id())).contains(saved);
    }

    @Test
    void roundTripsATaskWithACalendarName() {
        ScheduledTask saved = adapter.save(new ScheduledTask(
                UUID.randomUUID(),
                "daily-report",
                "reports",
                sample(new TriggerDefinition.Cron("0 0 8 * * ?")).jobDefinitionId(),
                new TriggerDefinition.Cron("0 0 8 * * ?"),
                "bankHolidays",
                "UTC",
                5,
                "desc"));

        assertThat(adapter.findById(saved.id())).contains(saved);
    }

    @Test
    void roundTripsADailyTimeIntervalTriggerTask() {
        var trigger = new TriggerDefinition.DailyTimeInterval(LocalTime.of(9, 0), LocalTime.of(17, 0), 15);

        ScheduledTask saved = adapter.save(sample(trigger));

        assertThat(adapter.findById(saved.id())).contains(saved);
    }

    @Test
    void savesAndReadsStartAtForCalendarInterval() {
        var at = java.time.LocalDateTime.of(2026, 12, 8, 8, 0);
        ScheduledTask saved = adapter.save(sample(new TriggerDefinition.CalendarInterval(2, at)));

        var found = adapter.findById(saved.id()).orElseThrow();

        assertThat(((TriggerDefinition.CalendarInterval) found.trigger()).startAt())
                .isEqualTo(at);
    }

    @Test
    void searchFiltersByNameAndPaginates() {
        adapter.save(sample(new TriggerDefinition.Simple(60, 0)));

        PageResult<ScheduledTask> result = adapter.search("daily", PageRequest.of(0, 10));

        assertThat(result.content()).hasSize(1);
        assertThat(result.totalElements()).isEqualTo(1);
    }

    @Test
    void existsByJobDefinitionIdSeesLiveTasksOnlyAfterSoftDelete() {
        ScheduledTask saved = adapter.save(sample(new TriggerDefinition.Simple(60, 0)));

        assertThat(adapter.existsByJobDefinitionId(saved.jobDefinitionId())).isTrue();
        assertThat(adapter.existsByJobDefinitionId(UUID.randomUUID())).isFalse();

        adapter.delete(saved.id());

        assertThat(adapter.existsByJobDefinitionId(saved.jobDefinitionId())).isFalse();
    }

    @Test
    void deletedTaskIsNoLongerFound() {
        ScheduledTask saved = adapter.save(sample(new TriggerDefinition.Simple(60, 0)));

        adapter.delete(saved.id());

        assertThat(adapter.findById(saved.id())).isEmpty();
    }

    @Test
    void markPausedThenPauseInfoThenClearPaused() {
        ScheduledTask paused = adapter.save(sample(new TriggerDefinition.Cron("0 0 1 * * ?")));
        ScheduledTask running = adapter.save(sample(new TriggerDefinition.Cron("0 0 2 * * ?")));
        UUID actor = UUID.randomUUID();
        Instant at = Instant.parse("2026-12-03T10:00:00Z");

        adapter.markPaused(paused.id(), actor, at);

        assertThat(adapter.pauseInfo(List.of(paused.id(), running.id())))
                .containsOnlyKeys(paused.id())
                .containsEntry(paused.id(), new PauseInfo(actor, at));

        adapter.clearPaused(paused.id());

        assertThat(adapter.pauseInfo(List.of(paused.id(), running.id()))).isEmpty();
    }

    @Test
    void savePreservesPauseColumnsOfExistingRow() {
        ScheduledTask task = adapter.save(sample(new TriggerDefinition.Cron("0 0 1 * * ?")));
        UUID actor = UUID.randomUUID();
        Instant at = Instant.parse("2026-12-03T10:00:00Z");
        adapter.markPaused(task.id(), actor, at);

        adapter.save(new ScheduledTask(
                task.id(),
                task.name(),
                task.group(),
                task.jobDefinitionId(),
                task.trigger(),
                task.timezoneId(),
                task.priority(),
                "changed description"));

        assertThat(adapter.pauseInfo(List.of(task.id()))).containsEntry(task.id(), new PauseInfo(actor, at));
        assertThat(adapter.findById(task.id()).orElseThrow().description()).isEqualTo("changed description");
    }

    // Hàng cũ có timezone_id sai (trước khi có kiểm tra) vẫn phải đọc và liệt kê được (spec §4.0 điều chỉnh).
    @Test
    void rowWithInvalidTimezoneIsStillReadableAndListed() {
        ScheduledTask saved = adapter.save(sample(new TriggerDefinition.Cron("0 0 1 * * ?")));
        entityManager.flush();
        entityManager
                .createNativeQuery("update tasks set timezone_id = 'Not/AZone' where id = :id")
                .setParameter("id", saved.id())
                .executeUpdate();
        entityManager.clear();

        assertThat(adapter.findById(saved.id()).orElseThrow().timezoneId()).isEqualTo("Not/AZone");
        assertThat(adapter.search("daily", PageRequest.of(0, 10)).content())
                .extracting(ScheduledTask::timezoneId)
                .containsExactly("Not/AZone");
    }
}
