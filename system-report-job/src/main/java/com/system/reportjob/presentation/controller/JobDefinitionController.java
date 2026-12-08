package com.system.reportjob.presentation.controller;

import java.util.List;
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

import com.system.reportjob.domain.model.JobDefinitionSummary;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.infrastructure.common.ApiResponse;
import com.system.reportjob.infrastructure.common.PageResponse;
import com.system.reportjob.infrastructure.security.CurrentActor;
import com.system.reportjob.infrastructure.security.JobPermissions;
import com.system.reportjob.presentation.dto.request.CreateJobDefinitionRequest;
import com.system.reportjob.presentation.dto.request.UpdateJobDefinitionRequest;
import com.system.reportjob.presentation.dto.response.JobDefinitionListItemResponse;
import com.system.reportjob.presentation.dto.response.JobDefinitionResponse;
import com.system.reportjob.presentation.dto.response.JobTypeResponse;
import com.system.reportjob.usecase.ports.in.CreateJobDefinitionCommand;
import com.system.reportjob.usecase.ports.in.JobDefinitionUseCase;
import com.system.reportjob.usecase.ports.in.UpdateJobDefinitionCommand;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController
@RequestMapping("/api/job-definitions")
@Tag(name = "Job definition", description = "Job definition management")
@SecurityRequirement(name = "bearerAuth")
public class JobDefinitionController {

    private final JobDefinitionUseCase jobDefinitionUseCase;

    public JobDefinitionController(JobDefinitionUseCase jobDefinitionUseCase) {
        this.jobDefinitionUseCase = jobDefinitionUseCase;
    }

    @GetMapping
    public ApiResponse<PageResponse<JobDefinitionListItemResponse>> search(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String jobType,
            Pageable pageable,
            Authentication authentication) {
        boolean canSeeExpression = CurrentActor.has(authentication, JobPermissions.DEFINITION_MANAGE);
        PageResult<JobDefinitionSummary> result = jobDefinitionUseCase.search(keyword, jobType, pageable);
        return ApiResponse.ok(PageResponse.from(result, s -> JobDefinitionListItemResponse.from(s, canSeeExpression)));
    }

    @GetMapping("/job-types")
    public ApiResponse<List<JobTypeResponse>> jobTypes() {
        return ApiResponse.ok(jobDefinitionUseCase.jobTypes().stream()
                .map(JobTypeResponse::from)
                .toList());
    }

    @GetMapping("/{id}")
    public ApiResponse<JobDefinitionListItemResponse> get(@PathVariable UUID id, Authentication authentication) {
        boolean canSeeExpression = CurrentActor.has(authentication, JobPermissions.DEFINITION_MANAGE);
        return ApiResponse.ok(JobDefinitionListItemResponse.from(jobDefinitionUseCase.get(id), canSeeExpression));
    }

    @PostMapping
    public ApiResponse<JobDefinitionResponse> create(@RequestBody @Valid CreateJobDefinitionRequest request) {
        var definition = jobDefinitionUseCase.create(
                new CreateJobDefinitionCommand(request.jobType(), request.expression(), request.description()));
        return ApiResponse.ok(JobDefinitionResponse.from(definition));
    }

    @PutMapping("/{id}")
    public ApiResponse<JobDefinitionResponse> update(
            @PathVariable UUID id, @RequestBody @Valid UpdateJobDefinitionRequest request) {
        var definition = jobDefinitionUseCase.update(
                id, new UpdateJobDefinitionCommand(request.jobType(), request.expression(), request.description()));
        return ApiResponse.ok(JobDefinitionResponse.from(definition));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable UUID id) {
        jobDefinitionUseCase.delete(id);
        return ApiResponse.ok();
    }
}
