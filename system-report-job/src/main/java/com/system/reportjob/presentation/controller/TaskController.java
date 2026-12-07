package com.system.reportjob.presentation.controller;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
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
import com.system.reportjob.domain.model.TaskOverview;
import com.system.reportjob.domain.model.TriggerDefinition;
import com.system.reportjob.domain.model.TriggerState;
import com.system.reportjob.domain.model.TriggerType;
import com.system.reportjob.infrastructure.common.ApiResponse;
import com.system.reportjob.infrastructure.common.PageResponse;
import com.system.reportjob.infrastructure.security.CurrentActor;
import com.system.reportjob.infrastructure.security.JobPermissions;
import com.system.reportjob.presentation.dto.request.CreateTaskRequest;
import com.system.reportjob.presentation.dto.request.NewJobDefinitionRequest;
import com.system.reportjob.presentation.dto.request.SchedulePreviewRequest;
import com.system.reportjob.presentation.dto.response.CreateTaskResponse;
import com.system.reportjob.presentation.dto.response.SchedulePreviewResponse;
import com.system.reportjob.presentation.dto.response.TaskDetailResponse;
import com.system.reportjob.presentation.dto.response.TaskOverviewResponse;
import com.system.reportjob.presentation.mapper.TriggerRequestMapper;
import com.system.reportjob.usecase.ports.in.CreateJobDefinitionCommand;
import com.system.reportjob.usecase.ports.in.CreateTaskCommand;
import com.system.reportjob.usecase.ports.in.TaskManagementUseCase;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController
@RequestMapping("/api/tasks")
@Tag(name = "Task", description = "Task management")
@SecurityRequirement(name = "bearerAuth")
public class TaskController {

    private static final int DEFAULT_PREVIEW_COUNT = 5;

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
    public ApiResponse<CreateTaskResponse> create(
            @RequestBody @Valid CreateTaskRequest request, Authentication authentication) {
        if (request.newJobDefinition() != null && !CurrentActor.has(authentication, JobPermissions.DEFINITION_MANAGE)) {
            throw new AccessDeniedException("Thiếu quyền " + JobPermissions.DEFINITION_MANAGE);
        }
        return ApiResponse.ok(CreateTaskResponse.from(taskManagementUseCase.create(toCommand(request))));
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

    @PostMapping("/schedule-preview")
    public ApiResponse<SchedulePreviewResponse> schedulePreview(@RequestBody @Valid SchedulePreviewRequest request) {
        TriggerDefinition trigger = toTrigger(
                request.triggerType(),
                request.cronExpression(),
                request.intervalInSeconds(),
                request.repeatCount(),
                request.intervalInDays(),
                request.intervalInMinutes(),
                request.startingDailyAt(),
                request.endingDailyAt(),
                request.startAt());
        int count = request.count() == null ? DEFAULT_PREVIEW_COUNT : request.count();
        return ApiResponse.ok(SchedulePreviewResponse.from(
                taskManagementUseCase.previewSchedule(trigger, request.timezoneId(), count)));
    }

    private static TriggerDefinition toTrigger(
            TriggerType type,
            String cronExpression,
            Integer intervalInSeconds,
            Integer repeatCount,
            Integer intervalInDays,
            Integer intervalInMinutes,
            LocalTime startingDailyAt,
            LocalTime endingDailyAt,
            LocalDateTime startAt) {
        return TriggerRequestMapper.toTrigger(
                type,
                cronExpression,
                intervalInSeconds,
                repeatCount,
                intervalInDays,
                intervalInMinutes,
                startingDailyAt,
                endingDailyAt,
                startAt);
    }

    private CreateTaskCommand toCommand(CreateTaskRequest request) {
        TriggerDefinition trigger = toTrigger(
                request.triggerType(),
                request.cronExpression(),
                request.intervalInSeconds(),
                request.repeatCount(),
                request.intervalInDays(),
                request.intervalInMinutes(),
                request.startingDailyAt(),
                request.endingDailyAt(),
                request.startAt());
        NewJobDefinitionRequest def = request.newJobDefinition();
        return new CreateTaskCommand(
                request.name(),
                request.group(),
                request.jobDefinitionId(),
                trigger,
                request.calendarName(),
                request.timezoneId(),
                request.priority(),
                request.description(),
                def == null ? null : new CreateJobDefinitionCommand(def.jobType(), def.expression(), def.description()),
                Boolean.TRUE.equals(request.startNow()));
    }
}
