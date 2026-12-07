package com.system.reportjob.infrastructure.jobactions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.system.reportjob.domain.exception.BusinessException;
import com.system.reportjob.domain.exception.ErrorCode;
import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.JobResult;
import com.system.reportjob.domain.model.JobTypeInfo;

class JobActionRegistryTest {

    @Test
    void dispatchesToMatchingAction() {
        AtomicReference<JobDefinition> executed = new AtomicReference<>();
        JobAction echoAction = new JobAction() {
            @Override
            public String jobType() {
                return "ECHO";
            }

            @Override
            public JobResult execute(JobDefinition definition) {
                executed.set(definition);
                return JobResult.succeeded(Map.of("k", "v"));
            }
        };
        JobActionRegistry registry = new JobActionRegistry(List.of(echoAction), new ObjectMapper());
        JobDefinition definition = new JobDefinition(UUID.randomUUID(), "ECHO", "{}", null);

        JobResult result = registry.execute(definition);

        assertThat(executed.get()).isEqualTo(definition);
        assertThat(result.outcome()).isEqualTo(JobResult.Outcome.SUCCEEDED);
        assertThat(result.summary()).containsEntry("k", "v");
    }

    @Test
    void throwsWhenNoActionMatches() {
        JobActionRegistry registry = new JobActionRegistry(List.of(), new ObjectMapper());
        JobDefinition definition = new JobDefinition(UUID.randomUUID(), "UNKNOWN", "{}", null);

        assertThatThrownBy(() -> registry.execute(definition)).isInstanceOf(BusinessException.class);
    }

    private static JobAction stub(String type, String sample) {
        return new JobAction() {
            @Override
            public String jobType() {
                return type;
            }

            @Override
            public String sampleExpression() {
                return sample;
            }

            @Override
            public JobResult execute(JobDefinition definition) {
                return JobResult.succeeded(Map.of());
            }
        };
    }

    private JobActionRegistry registryWithAllTypes() {
        return new JobActionRegistry(
                List.of(
                        stub("HTTP_CALL", "{\"url\":\"https://example.invalid/x\"}"),
                        stub("ECHO", "{}"),
                        stub("EXPORT_USERS", "{}"),
                        stub("BANK_SALARY_PAYROLL", "{\"companyCode\":\"<code>\"}"),
                        stub("BANKING_EOD", "{}")),
                new ObjectMapper());
    }

    @Test
    void validateRejectsUnknownJobType() {
        JobActionRegistry registry = registryWithAllTypes();

        assertThatThrownBy(() -> registry.validate("NOPE", null))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.JOB_TYPE_UNKNOWN);
    }

    @Test
    void validateRejectsBrokenJson() {
        JobActionRegistry registry = registryWithAllTypes();

        assertThatThrownBy(() -> registry.validate("HTTP_CALL", "{url:"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void validateAcceptsJsonNullAndArray() {
        JobActionRegistry registry = registryWithAllTypes();

        assertThatNoException().isThrownBy(() -> registry.validate("HTTP_CALL", "null"));
        assertThatNoException().isThrownBy(() -> registry.validate("HTTP_CALL", "[]"));
        assertThatNoException().isThrownBy(() -> registry.validate("HTTP_CALL", null));
    }

    @Test
    void jobTypesListsEveryActionSortedWithParsableSample() {
        JobActionRegistry registry = registryWithAllTypes();

        assertThat(registry.jobTypes())
                .extracting(JobTypeInfo::jobType)
                .containsExactly("BANKING_EOD", "BANK_SALARY_PAYROLL", "ECHO", "EXPORT_USERS", "HTTP_CALL");
        registry.jobTypes().forEach(i -> assertThatNoException()
                .isThrownBy(() -> new ObjectMapper().readTree(i.sampleExpression())));
    }
}
