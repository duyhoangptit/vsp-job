package com.system.reportjob.usecase.service;

import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import com.system.reportjob.domain.exception.ExecutionNotFoundException;
import com.system.reportjob.domain.model.HistoryQuery;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.domain.model.TaskExecutionRecord;
import com.system.reportjob.usecase.ports.in.TaskHistoryQueryUseCase;
import com.system.reportjob.usecase.ports.out.TaskExecutionHistoryRepositoryPort;

@Service
public class TaskHistoryQueryService implements TaskHistoryQueryUseCase {

    private final TaskExecutionHistoryRepositoryPort repositoryPort;

    public TaskHistoryQueryService(TaskExecutionHistoryRepositoryPort repositoryPort) {
        this.repositoryPort = repositoryPort;
    }

    @Override
    public PageResult<TaskExecutionRecord> search(HistoryQuery query, Pageable pageable) {
        return repositoryPort.search(query, pageable);
    }

    @Override
    public TaskExecutionRecord getById(UUID id) {
        return repositoryPort.findById(id).orElseThrow(() -> new ExecutionNotFoundException(id));
    }
}
