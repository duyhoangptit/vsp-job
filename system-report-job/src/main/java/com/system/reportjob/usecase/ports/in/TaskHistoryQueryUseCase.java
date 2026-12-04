package com.system.reportjob.usecase.ports.in;

import java.util.UUID;

import org.springframework.data.domain.Pageable;

import com.system.reportjob.domain.model.HistoryQuery;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.domain.model.TaskExecutionRecord;

public interface TaskHistoryQueryUseCase {
    PageResult<TaskExecutionRecord> search(HistoryQuery query, Pageable pageable);

    /** Chi tiết một lần chạy; ném {@code ExecutionNotFoundException} nếu không có. */
    TaskExecutionRecord getById(UUID id);
}
