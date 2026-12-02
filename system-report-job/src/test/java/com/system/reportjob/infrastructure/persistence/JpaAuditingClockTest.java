package com.system.reportjob.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.system.reportjob.infrastructure.persistence.entity.JobDefinitionEntity;
import com.system.reportjob.infrastructure.persistence.repository.JobDefinitionJpaRepository;
import com.system.reportjob.infrastructure.time.ClockConfig;
import com.system.reportjob.infrastructure.time.SystemClock;

/** created_at / updated_at follow the business clock (VSP system clock override), not JVM real time. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Testcontainers
@Import({JpaAuditingConfig.class, ClockConfig.class})
class JpaAuditingClockTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    SystemClock clock;

    @Autowired
    JobDefinitionJpaRepository repository;

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @Test
    void timestampsComeFromTheOverriddenClock() {
        Instant fixed = Instant.parse("2030-01-31T17:00:00Z");
        clock.setFixed(fixed);
        JobDefinitionEntity entity = new JobDefinitionEntity();
        entity.setId(UUID.randomUUID());
        entity.setJobType("ECHO");
        JobDefinitionEntity saved = repository.saveAndFlush(entity);
        assertThat(saved.getCreatedAt()).isEqualTo(fixed);
        assertThat(saved.getUpdatedAt()).isEqualTo(fixed);

        clock.setFixed(fixed.plus(Duration.ofDays(1)));
        saved.setDescription("changed");
        JobDefinitionEntity updated = repository.saveAndFlush(saved);
        assertThat(updated.getCreatedAt()).isEqualTo(fixed);
        assertThat(updated.getUpdatedAt()).isEqualTo(fixed.plus(Duration.ofDays(1)));
    }

    @Test
    void realTimeWhenNotOverridden() {
        JobDefinitionEntity entity = new JobDefinitionEntity();
        entity.setId(UUID.randomUUID());
        entity.setJobType("ECHO");
        Instant before = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        JobDefinitionEntity saved = repository.saveAndFlush(entity);
        assertThat(saved.getCreatedAt()).isAfterOrEqualTo(before.minusSeconds(1));
    }
}
