package com.system.reportjob.infrastructure.persistence.adapter;

import static org.assertj.core.api.Assertions.assertThat;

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

import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.JobDefinitionSummary;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.domain.model.TriggerType;
import com.system.reportjob.infrastructure.persistence.JpaAuditingConfig;
import com.system.reportjob.infrastructure.persistence.entity.TaskEntity;
import com.system.reportjob.infrastructure.persistence.repository.TaskJpaRepository;
import com.system.reportjob.infrastructure.time.ClockConfig;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Testcontainers
@Import({JobDefinitionRepositoryAdapter.class, JpaAuditingConfig.class, ClockConfig.class})
class JobDefinitionRepositoryAdapterTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    JobDefinitionRepositoryAdapter adapter;

    @Autowired
    TaskJpaRepository taskJpaRepository;

    @Test
    void savesAndReloadsAJobDefinition() {
        JobDefinition definition = new JobDefinition(UUID.randomUUID(), "HTTP_CALL", "{\"url\":\"http://x\"}", "desc");

        JobDefinition saved = adapter.save(definition);

        assertThat(adapter.findById(saved.id())).contains(saved);
    }

    @Test
    void deletedJobDefinitionIsNoLongerFound() {
        JobDefinition definition = new JobDefinition(UUID.randomUUID(), "ECHO", "{}", null);
        JobDefinition saved = adapter.save(definition);

        adapter.delete(saved.id());

        assertThat(adapter.findById(saved.id())).isEmpty();
    }

    @Test
    void findAllByIdsReturnsExistingAndOmitsMissing() {
        JobDefinition a = adapter.save(new JobDefinition(UUID.randomUUID(), "ECHO", "{}", null));
        JobDefinition b = adapter.save(new JobDefinition(UUID.randomUUID(), "ECHO", "{}", null));
        UUID missing = UUID.randomUUID();

        assertThat(adapter.findAllByIds(java.util.List.of(a.id(), b.id(), missing)))
                .containsOnlyKeys(a.id(), b.id())
                .containsEntry(a.id(), a);
    }

    private void saveTask(UUID definitionId, boolean deleted) {
        TaskEntity task = new TaskEntity();
        task.setId(UUID.randomUUID());
        task.setName("task-" + UUID.randomUUID());
        task.setTaskGroup("G");
        task.setJobDefinitionId(definitionId);
        task.setTriggerType(TriggerType.CRON);
        task.setCronExpression("0 0 1 * * ?");
        task.setDeleted(deleted);
        taskJpaRepository.saveAndFlush(task);
    }

    @Test
    void searchCountsTasksPerDefinitionAndFiltersByKeyword() {
        JobDefinition a = adapter.save(new JobDefinition(UUID.randomUUID(), "HTTP_CALL", "{}", "Gửi Báo cáo ngày"));
        JobDefinition b = adapter.save(new JobDefinition(UUID.randomUUID(), "ECHO", "{}", "Khác"));
        saveTask(a.id(), false);
        saveTask(a.id(), false);
        saveTask(a.id(), false);
        saveTask(a.id(), true);

        PageResult<JobDefinitionSummary> byKeyword = adapter.search("báo cáo", null, PageRequest.of(0, 10));
        assertThat(byKeyword.content()).extracting(x -> x.definition().id()).containsExactly(a.id());
        assertThat(byKeyword.content().get(0).taskCount()).isEqualTo(3);
        assertThat(byKeyword.totalElements()).isEqualTo(1);

        PageResult<JobDefinitionSummary> all = adapter.search(null, null, PageRequest.of(0, 10));
        assertThat(all.content()).extracting(x -> x.definition().id()).contains(a.id(), b.id());
        assertThat(all.content().stream()
                        .filter(x -> x.definition().id().equals(b.id()))
                        .findFirst()
                        .orElseThrow()
                        .taskCount())
                .isZero();

        assertThat(adapter.search(null, "ECHO", PageRequest.of(0, 10)).content())
                .extracting(x -> x.definition().id())
                .containsExactly(b.id());
        assertThat(adapter.findSummaryById(a.id()).orElseThrow().taskCount()).isEqualTo(3);
    }
}
