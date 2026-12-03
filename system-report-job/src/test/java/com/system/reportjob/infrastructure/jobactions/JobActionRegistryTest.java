package com.system.reportjob.infrastructure.jobactions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.system.reportjob.domain.exception.BusinessException;
import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.JobResult;

class JobActionRegistryTest {

    @Test
    void dispatchesToMatchingAction() {
        AtomicReference<JobDefinition> executed = new AtomicReference<>();
        JobAction echoAction = new JobAction() {
            @Override
            public boolean matches(String jobType) {
                return "ECHO".equals(jobType);
            }

            @Override
            public JobResult execute(JobDefinition definition) {
                executed.set(definition);
                return JobResult.succeeded(Map.of("k", "v"));
            }
        };
        JobActionRegistry registry = new JobActionRegistry(List.of(echoAction));
        JobDefinition definition = new JobDefinition(UUID.randomUUID(), "ECHO", "{}", null);

        JobResult result = registry.execute(definition);

        assertThat(executed.get()).isEqualTo(definition);
        assertThat(result.outcome()).isEqualTo(JobResult.Outcome.SUCCEEDED);
        assertThat(result.summary()).containsEntry("k", "v");
    }

    @Test
    void throwsWhenNoActionMatches() {
        JobActionRegistry registry = new JobActionRegistry(List.of());
        JobDefinition definition = new JobDefinition(UUID.randomUUID(), "UNKNOWN", "{}", null);

        assertThatThrownBy(() -> registry.execute(definition)).isInstanceOf(BusinessException.class);
    }
}
