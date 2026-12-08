package com.system.reportjob.usecase.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.system.reportjob.domain.exception.BusinessException;
import com.system.reportjob.domain.exception.ErrorCode;
import com.system.reportjob.domain.exception.JobDefinitionInUseException;
import com.system.reportjob.domain.exception.JobDefinitionNotFoundException;
import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.JobDefinitionSummary;
import com.system.reportjob.domain.model.JobTypeInfo;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.usecase.ports.in.CreateJobDefinitionCommand;
import com.system.reportjob.usecase.ports.in.UpdateJobDefinitionCommand;
import com.system.reportjob.usecase.ports.out.JobActionExecutorPort;
import com.system.reportjob.usecase.ports.out.JobDefinitionRepositoryPort;
import com.system.reportjob.usecase.ports.out.TaskRepositoryPort;

class JobDefinitionServiceTest {

    private JobDefinitionRepositoryPort repositoryPort;
    private TaskRepositoryPort taskRepositoryPort;
    private JobActionExecutorPort jobActionExecutorPort;
    private JobDefinitionService service;

    @BeforeEach
    void setUp() {
        repositoryPort = mock(JobDefinitionRepositoryPort.class);
        taskRepositoryPort = mock(TaskRepositoryPort.class);
        jobActionExecutorPort = mock(JobActionExecutorPort.class);
        service = new JobDefinitionService(repositoryPort, taskRepositoryPort, jobActionExecutorPort);
    }

    @Test
    void createSavesNewJobDefinition() {
        when(repositoryPort.save(any(JobDefinition.class))).thenAnswer(inv -> inv.getArgument(0));

        JobDefinition result = service.create(new CreateJobDefinitionCommand("HTTP_CALL", "{}", "desc"));

        assertThat(result.jobType()).isEqualTo("HTTP_CALL");
        verify(repositoryPort).save(any(JobDefinition.class));
    }

    @Test
    void updateActuallyUpdatesTheRecord() {
        UUID id = UUID.randomUUID();
        JobDefinition existing = new JobDefinition(id, "HTTP_CALL", "{}", "old");
        when(repositoryPort.findById(id)).thenReturn(Optional.of(existing));
        when(repositoryPort.save(any(JobDefinition.class))).thenAnswer(inv -> inv.getArgument(0));

        JobDefinition result = service.update(id, new UpdateJobDefinitionCommand("ECHO", "{\"msg\":\"hi\"}", "new"));

        assertThat(result.jobType()).isEqualTo("ECHO");
        assertThat(result.description()).isEqualTo("new");
        verify(repositoryPort, never()).delete(any());
    }

    @Test
    void updateThrowsWhenMissing() {
        UUID id = UUID.randomUUID();
        when(repositoryPort.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(id, new UpdateJobDefinitionCommand("ECHO", "{}", null)))
                .isInstanceOf(JobDefinitionNotFoundException.class);
    }

    @Test
    void deleteDelegatesToRepositoryPort() {
        UUID id = UUID.randomUUID();
        when(taskRepositoryPort.existsByJobDefinitionId(id)).thenReturn(false);

        service.delete(id);

        verify(repositoryPort).delete(id);
    }

    @Test
    void deleteRejectedWhenStillReferencedByATask() {
        UUID id = UUID.randomUUID();
        when(taskRepositoryPort.existsByJobDefinitionId(id)).thenReturn(true);

        assertThatThrownBy(() -> service.delete(id))
                .isInstanceOf(JobDefinitionInUseException.class)
                .extracting(e -> ((JobDefinitionInUseException) e).getErrorCode())
                .isEqualTo(ErrorCode.JOB_DEFINITION_IN_USE);

        verify(repositoryPort, never()).delete(any());
    }

    @Test
    void blankExpressionIsTreatedAsNull() {
        when(repositoryPort.save(any(JobDefinition.class))).thenAnswer(inv -> inv.getArgument(0));

        JobDefinition result = service.create(new CreateJobDefinitionCommand("ECHO", "   ", null));

        assertThat(result.expression()).isNull();
        verify(jobActionExecutorPort).validate("ECHO", null);
    }

    @Test
    void createRejectsUnknownJobTypeWithoutSaving() {
        doThrow(new BusinessException(ErrorCode.JOB_TYPE_UNKNOWN, "NOPE"))
                .when(jobActionExecutorPort)
                .validate("NOPE", "{}");

        assertThatThrownBy(() -> service.create(new CreateJobDefinitionCommand("NOPE", "{}", null)))
                .isInstanceOf(BusinessException.class);

        verify(repositoryPort, never()).save(any());
    }

    @Test
    void updateRejectsInvalidExpressionWithoutSaving() {
        UUID id = UUID.randomUUID();
        when(repositoryPort.findById(id)).thenReturn(Optional.of(new JobDefinition(id, "ECHO", "{}", null)));
        doThrow(new BusinessException(ErrorCode.VALIDATION_ERROR, "x"))
                .when(jobActionExecutorPort)
                .validate("ECHO", "{bad");

        assertThatThrownBy(() -> service.update(id, new UpdateJobDefinitionCommand("ECHO", "{bad", null)))
                .isInstanceOf(BusinessException.class);

        verify(repositoryPort, never()).save(any());
    }

    @Test
    void searchDelegatesToRepository() {
        var pageable = org.springframework.data.domain.PageRequest.of(0, 5);
        var expected = new PageResult<JobDefinitionSummary>(List.of(), 0, 5, 0, 0);
        when(repositoryPort.search("k", "ECHO", pageable)).thenReturn(expected);

        assertThat(service.search("k", "ECHO", pageable)).isSameAs(expected);
    }

    @Test
    void getReturnsSummaryOrThrowsNotFound() {
        UUID id = UUID.randomUUID();
        var summary = new JobDefinitionSummary(new JobDefinition(id, "ECHO", "{}", null), 2);
        when(repositoryPort.findSummaryById(id)).thenReturn(Optional.of(summary));
        assertThat(service.get(id)).isEqualTo(summary);

        UUID missing = UUID.randomUUID();
        when(repositoryPort.findSummaryById(missing)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(missing)).isInstanceOf(JobDefinitionNotFoundException.class);
    }

    @Test
    void jobTypesComeFromExecutorPort() {
        var types = List.of(new JobTypeInfo("ECHO", "{}"));
        when(jobActionExecutorPort.jobTypes()).thenReturn(types);

        assertThat(service.jobTypes()).isEqualTo(types);
    }
}
