package com.system.reportjob.usecase.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;

import com.system.reportjob.domain.exception.ExecutionNotFoundException;
import com.system.reportjob.domain.model.HistoryQuery;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.domain.model.TaskExecutionRecord;
import com.system.reportjob.usecase.ports.out.TaskExecutionHistoryRepositoryPort;

class TaskHistoryQueryServiceTest {

    @Test
    void searchDelegatesToRepositoryPort() {
        TaskExecutionHistoryRepositoryPort repositoryPort = mock(TaskExecutionHistoryRepositoryPort.class);
        PageResult<TaskExecutionRecord> expected = new PageResult<>(List.of(), 0, 20, 0, 0);
        HistoryQuery query = new HistoryQuery(null, "daily-report", null, null, null, null);
        when(repositoryPort.search(query, PageRequest.of(0, 20))).thenReturn(expected);
        TaskHistoryQueryService service = new TaskHistoryQueryService(repositoryPort);

        PageResult<TaskExecutionRecord> result = service.search(query, PageRequest.of(0, 20));

        assertThat(result).isSameAs(expected);
    }

    @Test
    void getByIdReturnsRecord() {
        TaskExecutionHistoryRepositoryPort repositoryPort = mock(TaskExecutionHistoryRepositoryPort.class);
        UUID id = UUID.randomUUID();
        TaskExecutionRecord record = new TaskExecutionRecord(id, UUID.randomUUID(), "t", null, null, null);
        when(repositoryPort.findById(id)).thenReturn(Optional.of(record));

        assertThat(new TaskHistoryQueryService(repositoryPort).getById(id)).isSameAs(record);
    }

    @Test
    void getByIdThrowsWhenMissing() {
        TaskExecutionHistoryRepositoryPort repositoryPort = mock(TaskExecutionHistoryRepositoryPort.class);
        UUID id = UUID.randomUUID();
        when(repositoryPort.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> new TaskHistoryQueryService(repositoryPort).getById(id))
                .isInstanceOf(ExecutionNotFoundException.class);
    }
}
