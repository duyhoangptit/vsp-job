package com.system.reportjob.presentation.controller;

import java.time.Instant;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.system.reportjob.domain.model.ExecutionStatus;
import com.system.reportjob.domain.model.HistoryQuery;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.domain.model.TaskExecutionRecord;
import com.system.reportjob.domain.model.TriggerSource;
import com.system.reportjob.infrastructure.common.ApiResponse;
import com.system.reportjob.infrastructure.common.PageResponse;
import com.system.reportjob.presentation.dto.response.TaskExecutionDetailResponse;
import com.system.reportjob.presentation.dto.response.TaskExecutionHistoryResponse;
import com.system.reportjob.usecase.ports.in.TaskHistoryQueryUseCase;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController
@RequestMapping("/api/task-history")
@Tag(name = "Task history", description = "Task execution history")
@SecurityRequirement(name = "bearerAuth")
public class TaskHistoryController {

    private final TaskHistoryQueryUseCase taskHistoryQueryUseCase;

    public TaskHistoryController(TaskHistoryQueryUseCase taskHistoryQueryUseCase) {
        this.taskHistoryQueryUseCase = taskHistoryQueryUseCase;
    }

    @GetMapping("/search")
    public ApiResponse<PageResponse<TaskExecutionHistoryResponse>> search(
            @RequestParam(required = false) UUID taskId,
            @RequestParam(required = false) String taskName,
            @RequestParam(required = false) ExecutionStatus status,
            @RequestParam(required = false) TriggerSource triggerSource,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            Pageable pageable) {
        HistoryQuery query = new HistoryQuery(taskId, taskName, status, triggerSource, from, to);
        PageResult<TaskExecutionRecord> result = taskHistoryQueryUseCase.search(query, pageable);
        return ApiResponse.ok(PageResponse.from(result, TaskExecutionHistoryResponse::from));
    }

    @GetMapping("/{id}")
    public ApiResponse<TaskExecutionDetailResponse> detail(@PathVariable UUID id) {
        return ApiResponse.ok(TaskExecutionDetailResponse.from(taskHistoryQueryUseCase.getById(id)));
    }
}
