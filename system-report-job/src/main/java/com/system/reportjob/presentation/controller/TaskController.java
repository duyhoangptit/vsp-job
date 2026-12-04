package com.system.reportjob.presentation.controller;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.data.domain.Pageable;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.domain.model.ScheduledTask;
import com.system.reportjob.domain.model.TaskOverview;
import com.system.reportjob.domain.model.TriggerDefinition;
import com.system.reportjob.domain.model.TriggerState;
import com.system.reportjob.domain.model.TriggerType;
import com.system.reportjob.infrastructure.common.ApiResponse;
import com.system.reportjob.infrastructure.common.PageResponse;
import com.system.reportjob.infrastructure.security.CurrentActor;
import com.system.reportjob.infrastructure.security.JobPermissions;
import com.system.reportjob.presentation.dto.request.CreateTaskRequest;
import com.system.reportjob.presentation.dto.response.TaskDetailResponse;
import com.system.reportjob.presentation.dto.response.TaskOverviewResponse;
import com.system.reportjob.presentation.dto.response.TaskResponse;
import com.system.reportjob.usecase.ports.in.CreateTaskCommand;
import com.system.reportjob.usecase.ports.in.TaskManagementUseCase;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController
@RequestMapping("/api/tasks")
@Tag(name = "Task", description = "Task management")
@SecurityRequirement(name = "bearerAuth")
public class TaskController {

    private final TaskManagementUseCase taskManagementUseCase;

    public TaskController(TaskManagementUseCase taskManagementUseCase) {
        this.taskManagementUseCase = taskManagementUseCase;
    }

    @GetMapping("/search")
    public ApiResponse<PageResponse<TaskOverviewResponse>> search(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) TriggerState state,
            Pageable pageable) {
        PageResult<TaskOverview> result = taskManagementUseCase.searchOverview(keyword, state, pageable);
        return ApiResponse.ok(PageResponse.from(result, TaskOverviewResponse::from));
    }

    @PostMapping
    public ApiResponse<TaskResponse> create(@RequestBody @Valid CreateTaskRequest request) {
        ScheduledTask task = taskManagementUseCase.create(toCommand(request));
        return ApiResponse.ok(TaskResponse.from(task));
    }

    @PostMapping("/start/{id}")
    public ApiResponse<Void> start(@PathVariable UUID id) {
        taskManagementUseCase.start(id);
        return ApiResponse.ok();
    }

    @PostMapping("/trigger-now/{id}")
    public ApiResponse<Void> triggerNow(@PathVariable UUID id, Authentication authentication) {
        taskManagementUseCase.triggerNow(id, CurrentActor.id(authentication));
        return ApiResponse.ok();
    }

    @GetMapping("/{id}")
    public ApiResponse<TaskDetailResponse> detail(@PathVariable UUID id, Authentication authentication) {
        boolean canSeeExpression = CurrentActor.has(authentication, JobPermissions.DEFINITION_MANAGE);
        return ApiResponse.ok(TaskDetailResponse.from(taskManagementUseCase.getOverview(id), canSeeExpression));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable UUID id) {
        taskManagementUseCase.delete(id);
        return ApiResponse.ok();
    }

    @PutMapping("/pause/{id}")
    public ApiResponse<Void> pause(@PathVariable UUID id, Authentication authentication) {
        taskManagementUseCase.pause(id, CurrentActor.id(authentication));
        return ApiResponse.ok();
    }

    @PutMapping("/resume/{id}")
    public ApiResponse<Void> resume(@PathVariable UUID id, Authentication authentication) {
        taskManagementUseCase.resume(id, CurrentActor.id(authentication));
        return ApiResponse.ok();
    }

    private CreateTaskCommand toCommand(CreateTaskRequest request) {
        TriggerType triggerType = request.triggerType();
        TriggerDefinition trigger =
                switch (triggerType) {
                    case CRON -> new TriggerDefinition.Cron(
                            require(request.cronExpression(), "cronExpression", triggerType));
                    case SIMPLE -> new TriggerDefinition.Simple(
                            require(request.intervalInSeconds(), "intervalInSeconds", triggerType),
                            require(request.repeatCount(), "repeatCount", triggerType));
                    case CALENDAR_INTERVAL -> new TriggerDefinition.CalendarInterval(
                            require(request.intervalInDays(), "intervalInDays", triggerType));
                    case DAILY_TIME_INTERVAL -> new TriggerDefinition.DailyTimeInterval(
                            require(request.startingDailyAt(), "startingDailyAt", triggerType),
                            require(request.endingDailyAt(), "endingDailyAt", triggerType),
                            require(request.intervalInMinutes(), "intervalInMinutes", triggerType));
                };
        return new CreateTaskCommand(
                request.name(),
                request.group(),
                request.jobDefinitionId(),
                trigger,
                request.calendarName(),
                request.timezoneId(),
                request.priority(),
                request.description());
    }

    /** Các field payload của trigger là optional trong DTO — thiếu thì trả 400 thay vì NPE/500. */
    private static <T> T require(T value, String field, TriggerType triggerType) {
        if (value == null) {
            throw new IllegalArgumentException(field + " là bắt buộc với triggerType " + triggerType);
        }
        return value;
    }
}
