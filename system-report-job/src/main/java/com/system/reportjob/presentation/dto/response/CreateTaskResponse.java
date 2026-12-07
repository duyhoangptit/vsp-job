package com.system.reportjob.presentation.dto.response;

import java.util.UUID;

import com.system.reportjob.usecase.ports.in.CreateTaskResult;

public record CreateTaskResponse(TaskResponse task, UUID jobDefinitionId, boolean scheduled, String scheduleError) {
    public static CreateTaskResponse from(CreateTaskResult result) {
        return new CreateTaskResponse(
                TaskResponse.from(result.task()),
                result.task().jobDefinitionId(),
                result.scheduled(),
                result.scheduleError());
    }
}
