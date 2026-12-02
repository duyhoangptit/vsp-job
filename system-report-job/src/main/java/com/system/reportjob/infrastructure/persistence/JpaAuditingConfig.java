package com.system.reportjob.infrastructure.persistence;

import java.time.Clock;
import java.util.Optional;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.auditing.DateTimeProvider;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;

/**
 * Central created/updated timestamps for JPA entities ({@code @CreatedDate} / {@code @LastModifiedDate} +
 * {@code AuditingEntityListener}): taken from the business {@link Clock}, so they follow the VSP system clock when it is
 * overridden. Replaces Hibernate's {@code @CreationTimestamp}/{@code @UpdateTimestamp}, which always use JVM real time.
 * {@code TaskExecutionHistoryEntity} deliberately keeps {@code @CreationTimestamp}: Quartz fires on real time.
 */
@Configuration(proxyBeanMethods = false)
@EnableJpaAuditing(dateTimeProviderRef = "clockDateTimeProvider")
public class JpaAuditingConfig {

    @Bean
    DateTimeProvider clockDateTimeProvider(Clock clock) {
        return () -> Optional.of(clock.instant());
    }
}
