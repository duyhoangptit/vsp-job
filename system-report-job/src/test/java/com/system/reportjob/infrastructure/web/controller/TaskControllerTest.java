package com.system.reportjob.infrastructure.web.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.system.reportjob.domain.exception.TaskNotFoundException;
import com.system.reportjob.domain.model.ExecutionStatus;
import com.system.reportjob.domain.model.FireTimes;
import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.domain.model.ScheduledTask;
import com.system.reportjob.domain.model.TaskExecutionRecord;
import com.system.reportjob.domain.model.TaskOverview;
import com.system.reportjob.domain.model.TriggerDefinition;
import com.system.reportjob.domain.model.TriggerSource;
import com.system.reportjob.domain.model.TriggerState;
import com.system.reportjob.infrastructure.common.GlobalExceptionHandler;
import com.system.reportjob.infrastructure.security.JobPermissions;
import com.system.reportjob.infrastructure.security.SecurityConfig;
import com.system.reportjob.presentation.controller.TaskController;
import com.system.reportjob.usecase.ports.in.SchedulePreview;
import com.system.reportjob.usecase.ports.in.TaskManagementUseCase;
import com.system.reportjob.usecase.ports.in.UpdateTaskCommand;

@WebMvcTest(TaskController.class)
@Import({SecurityConfig.class, GlobalExceptionHandler.class})
@ActiveProfiles("test")
class TaskControllerTest {

    @Autowired
    MockMvc mockMvc;

    static final UUID ACTOR = UUID.randomUUID();

    @MockitoBean
    JwtDecoder jwtDecoder;

    @MockitoBean
    TaskManagementUseCase taskManagementUseCase;

    static RequestPostProcessor as(String... perms) {
        SimpleGrantedAuthority[] authorities =
                java.util.Arrays.stream(perms).map(SimpleGrantedAuthority::new).toArray(SimpleGrantedAuthority[]::new);
        return jwt().jwt(j -> j.subject(ACTOR.toString())).authorities(authorities);
    }

    @Test
    void createReturnsCreatedTask() throws Exception {
        UUID jobDefinitionId = UUID.randomUUID();
        ScheduledTask task = new ScheduledTask(
                UUID.randomUUID(),
                "daily-report",
                "reports",
                jobDefinitionId,
                new TriggerDefinition.Cron("0 0 1 * * ?"),
                "UTC",
                5,
                null);
        when(taskManagementUseCase.create(any()))
                .thenReturn(new com.system.reportjob.usecase.ports.in.CreateTaskResult(task, false, null));

        mockMvc.perform(post("/api/tasks")
                        .with(as(JobPermissions.TASK_MANAGE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                """
								{"name":"daily-report","group":"reports","jobDefinitionId":"%s",
								"triggerType":"CRON","cronExpression":"0 0 1 * * ?"}
								"""
                                        .formatted(jobDefinitionId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.task.name").value("daily-report"));
    }

    @Test
    void createWithNewDefinitionRequiresDefinitionManage() throws Exception {
        mockMvc.perform(
                        post("/api/tasks")
                                .with(as(JobPermissions.TASK_MANAGE))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
								{"name":"n","group":"g","triggerType":"CRON","cronExpression":"0 0 1 * * ?",
								"newJobDefinition":{"jobType":"HTTP_CALL","expression":"{}"}}
								"""))
                .andExpect(status().isForbidden());
        verify(taskManagementUseCase, org.mockito.Mockito.never()).create(any());
    }

    @Test
    void createWithNewDefinitionAllowedWithDefinitionManage() throws Exception {
        UUID taskId = UUID.randomUUID();
        UUID defId = UUID.randomUUID();
        ScheduledTask task =
                new ScheduledTask(taskId, "n", "g", defId, new TriggerDefinition.Cron("0 0 1 * * ?"), "UTC", 5, null);
        when(taskManagementUseCase.create(any()))
                .thenReturn(new com.system.reportjob.usecase.ports.in.CreateTaskResult(task, true, null));

        mockMvc.perform(
                        post("/api/tasks")
                                .with(as(JobPermissions.TASK_MANAGE, JobPermissions.DEFINITION_MANAGE))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
								{"name":"n","group":"g","triggerType":"CRON","cronExpression":"0 0 1 * * ?",
								"startNow":true,
								"newJobDefinition":{"jobType":"HTTP_CALL","expression":"{}"}}
								"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scheduled").value(true))
                .andExpect(jsonPath("$.data.jobDefinitionId").value(defId.toString()));
    }

    @Test
    void createReturnsScheduledFlag() throws Exception {
        UUID taskId = UUID.randomUUID();
        UUID jobDefinitionId = UUID.randomUUID();
        ScheduledTask task = new ScheduledTask(
                taskId, "n", "g", jobDefinitionId, new TriggerDefinition.Cron("0 0 1 * * ?"), "UTC", 5, null);
        when(taskManagementUseCase.create(any()))
                .thenReturn(new com.system.reportjob.usecase.ports.in.CreateTaskResult(task, true, null));

        mockMvc.perform(post("/api/tasks")
                        .with(as(JobPermissions.TASK_MANAGE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                """
								{"name":"n","group":"g","jobDefinitionId":"%s","startNow":true,
								"triggerType":"CRON","cronExpression":"0 0 1 * * ?"}
								"""
                                        .formatted(jobDefinitionId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scheduled").value(true))
                .andExpect(jsonPath("$.data.task.id").value(taskId.toString()));
    }

    @Test
    void startReturnsOk() throws Exception {
        mockMvc.perform(post("/api/tasks/start/{id}", UUID.randomUUID()).with(as(JobPermissions.TASK_OPERATE)))
                .andExpect(status().isOk());
    }

    @Test
    void detailReturns404WhenTaskMissing() throws Exception {
        UUID taskId = UUID.randomUUID();
        when(taskManagementUseCase.getOverview(taskId)).thenThrow(new TaskNotFoundException(taskId));

        mockMvc.perform(get("/api/tasks/{id}", taskId).with(as(JobPermissions.TASK_VIEW)))
                .andExpect(status().isNotFound());
    }

    @Test
    void pauseReturnsOk() throws Exception {
        mockMvc.perform(put("/api/tasks/pause/{id}", UUID.randomUUID()).with(as(JobPermissions.TASK_OPERATE)))
                .andExpect(status().isOk());
    }

    @Test
    void createReturns400WhenSimpleTriggerMissesInterval() throws Exception {
        mockMvc.perform(post("/api/tasks")
                        .with(as(JobPermissions.TASK_MANAGE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                """
								{"name":"broken","group":"reports","jobDefinitionId":"%s","triggerType":"SIMPLE"}
								"""
                                        .formatted(UUID.randomUUID())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("intervalInSeconds")));
    }

    @Test
    void createReturns400WhenCronTriggerMissesExpression() throws Exception {
        mockMvc.perform(post("/api/tasks")
                        .with(as(JobPermissions.TASK_MANAGE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                """
								{"name":"broken","group":"reports","jobDefinitionId":"%s","triggerType":"CRON"}
								"""
                                        .formatted(UUID.randomUUID())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("cronExpression")));
    }

    @Test
    void createReturns400WhenTriggerTypeUnknown() throws Exception {
        mockMvc.perform(post("/api/tasks")
                        .with(as(JobPermissions.TASK_MANAGE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                """
								{"name":"broken","group":"reports","jobDefinitionId":"%s","triggerType":"NOPE"}
								"""
                                        .formatted(UUID.randomUUID())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("NOPE")));
    }

    @Test
    void triggerNowPassesCurrentActor() throws Exception {
        UUID taskId = UUID.randomUUID();

        mockMvc.perform(post("/api/tasks/trigger-now/{id}", taskId).with(as(JobPermissions.TASK_OPERATE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(taskManagementUseCase).triggerNow(taskId, ACTOR);
    }

    @Test
    void pausePassesActor() throws Exception {
        UUID taskId = UUID.randomUUID();

        mockMvc.perform(put("/api/tasks/pause/{id}", taskId).with(as(JobPermissions.TASK_OPERATE)))
                .andExpect(status().isOk());

        verify(taskManagementUseCase).pause(taskId, ACTOR);
    }

    private static TaskOverview overview(UUID taskId, UUID defId, TriggerState state) {
        ScheduledTask task = new ScheduledTask(
                taskId, "daily-report", "reports", defId, new TriggerDefinition.Cron("0 0 1 * * ?"), "UTC", 7, "d");
        TaskExecutionRecord last = new TaskExecutionRecord(
                UUID.randomUUID(),
                taskId,
                "daily-report",
                Instant.parse("2026-12-03T01:00:00Z"),
                Instant.parse("2026-12-03T01:00:02Z"),
                ExecutionStatus.SUCCEEDED,
                TriggerSource.SCHEDULED,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
        return new TaskOverview(
                task,
                new JobDefinition(defId, "HTTP_CALL", "{\"url\":\"x\"}", "call"),
                state,
                new FireTimes(Instant.parse("2026-12-03T01:00:00Z"), Instant.parse("2026-12-04T01:00:00Z")),
                null,
                null,
                last);
    }

    @Test
    void searchReturnsOverviewFields() throws Exception {
        UUID taskId = UUID.randomUUID();
        when(taskManagementUseCase.searchOverview(any(), any(), any()))
                .thenReturn(new PageResult<>(
                        List.of(overview(taskId, UUID.randomUUID(), TriggerState.NORMAL)), 0, 20, 1, 1));

        mockMvc.perform(get("/api/tasks/search").with(as(JobPermissions.TASK_VIEW)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.data[0].id").value(taskId.toString()))
                .andExpect(jsonPath("$.data.data[0].jobType").value("HTTP_CALL"))
                .andExpect(jsonPath("$.data.data[0].triggerType").value("CRON"))
                .andExpect(jsonPath("$.data.data[0].cronExpression").value("0 0 1 * * ?"))
                .andExpect(jsonPath("$.data.data[0].timezoneId").value("UTC"))
                .andExpect(jsonPath("$.data.data[0].state").value("NORMAL"))
                .andExpect(jsonPath("$.data.data[0].nextFireTime").value("2026-12-04T01:00:00Z"))
                .andExpect(jsonPath("$.data.data[0].lastRun.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.data[0].lastRun.durationMs").value(2000));
    }

    @Test
    void dailyIntervalTimesAreSerializedAsTimeStrings() throws Exception {
        UUID taskId = UUID.randomUUID();
        UUID defId = UUID.randomUUID();
        TaskOverview base = overview(taskId, defId, TriggerState.NORMAL);
        ScheduledTask daily = new ScheduledTask(
                taskId,
                "daily-window",
                "reports",
                defId,
                new TriggerDefinition.DailyTimeInterval(LocalTime.of(8, 0), LocalTime.of(17, 30), 15),
                "Asia/Ho_Chi_Minh",
                5,
                null);
        when(taskManagementUseCase.searchOverview(any(), any(), any()))
                .thenReturn(new PageResult<>(
                        List.of(new TaskOverview(
                                daily, base.definition(), base.state(), base.fireTimes(), null, null, base.lastRun())),
                        0,
                        20,
                        1,
                        1));

        // OpenAPI phải khớp hình JSON thật: chuỗi "HH:mm:ss", không phải object {hour,minute,...}
        mockMvc.perform(get("/api/tasks/search").with(as(JobPermissions.TASK_VIEW)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.data[0].triggerType").value("DAILY_TIME_INTERVAL"))
                .andExpect(jsonPath("$.data.data[0].startingDailyAt").value("08:00:00"))
                .andExpect(jsonPath("$.data.data[0].endingDailyAt").value("17:30:00"))
                .andExpect(jsonPath("$.data.data[0].intervalInMinutes").value(15));
    }

    @Test
    void searchPassesStateFilter() throws Exception {
        when(taskManagementUseCase.searchOverview(any(), any(), any()))
                .thenReturn(new PageResult<>(List.of(), 0, 20, 0, 0));

        mockMvc.perform(get("/api/tasks/search")
                        .param("keyword", "daily")
                        .param("state", "PAUSED")
                        .with(as(JobPermissions.TASK_VIEW)))
                .andExpect(status().isOk());

        verify(taskManagementUseCase).searchOverview(eq("daily"), eq(TriggerState.PAUSED), any());
    }

    @Test
    void detailHidesExpressionWithoutDefinitionManage() throws Exception {
        UUID taskId = UUID.randomUUID();
        when(taskManagementUseCase.getOverview(taskId))
                .thenReturn(overview(taskId, UUID.randomUUID(), TriggerState.NORMAL));

        mockMvc.perform(get("/api/tasks/{id}", taskId).with(as(JobPermissions.TASK_VIEW, JobPermissions.TASK_OPERATE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.task.state").value("NORMAL"))
                .andExpect(jsonPath("$.data.task.priority").value(7))
                .andExpect(jsonPath("$.data.triggerState").value("NORMAL"))
                .andExpect(jsonPath("$.data.jobDefinition.jobType").value("HTTP_CALL"))
                .andExpect(jsonPath("$.data.jobDefinition.expression").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void detailShowsExpressionWithDefinitionManage() throws Exception {
        UUID taskId = UUID.randomUUID();
        when(taskManagementUseCase.getOverview(taskId))
                .thenReturn(overview(taskId, UUID.randomUUID(), TriggerState.NORMAL));

        mockMvc.perform(get("/api/tasks/{id}", taskId)
                        .with(as(JobPermissions.TASK_VIEW, JobPermissions.DEFINITION_MANAGE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.jobDefinition.expression").value("{\"url\":\"x\"}"));
    }

    @Test
    void previewReturnsFireTimesAndEffectiveTimezone() throws Exception {
        when(taskManagementUseCase.previewSchedule(any(), eq("Asia/Ho_Chi_Minh"), eq(2)))
                .thenReturn(new SchedulePreview(
                        List.of(Instant.parse("2026-12-07T01:00:00Z"), Instant.parse("2026-12-14T01:00:00Z")),
                        java.time.ZoneId.of("Asia/Ho_Chi_Minh")));

        mockMvc.perform(
                        post("/api/tasks/schedule-preview")
                                .with(as(JobPermissions.TASK_MANAGE))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
								{"triggerType":"CRON","cronExpression":"0 0 8 ? * MON",
								"timezoneId":"Asia/Ho_Chi_Minh","count":2}
								"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fireTimes[0]").value("2026-12-07T01:00:00Z"))
                .andExpect(jsonPath("$.data.effectiveTimezoneId").value("Asia/Ho_Chi_Minh"));
    }

    @Test
    void previewDefaultsCountToFive() throws Exception {
        when(taskManagementUseCase.previewSchedule(any(), any(), eq(5)))
                .thenReturn(new SchedulePreview(List.of(), java.time.ZoneOffset.UTC));

        mockMvc.perform(post("/api/tasks/schedule-preview")
                        .with(as(JobPermissions.TASK_MANAGE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"triggerType\":\"SIMPLE\",\"intervalInSeconds\":60,\"repeatCount\":-1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.effectiveTimezoneId").value("Z"));
    }

    @Test
    void previewRejectsUnixFiveFieldCron() throws Exception {
        mockMvc.perform(post("/api/tasks/schedule-preview")
                        .with(as(JobPermissions.TASK_MANAGE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"triggerType\":\"CRON\",\"cronExpression\":\"0 8 * * 1\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("giây")));
    }

    @Test
    void previewRejectsCountAboveTwenty() throws Exception {
        when(taskManagementUseCase.previewSchedule(any(), any(), eq(21)))
                .thenThrow(new IllegalArgumentException("count phải trong khoảng 1-20"));

        mockMvc.perform(post("/api/tasks/schedule-preview")
                        .with(as(JobPermissions.TASK_MANAGE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"triggerType\":\"CRON\",\"cronExpression\":\"0 0 8 ? * MON\",\"count\":21}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("count")));
    }

    @Test
    void previewRejectsUnknownTimezone() throws Exception {
        when(taskManagementUseCase.previewSchedule(any(), eq("GMT+7 Ha Noi"), eq(5)))
                .thenThrow(new IllegalArgumentException("timezoneId không hợp lệ: GMT+7 Ha Noi"));

        mockMvc.perform(
                        post("/api/tasks/schedule-preview")
                                .with(as(JobPermissions.TASK_MANAGE))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"triggerType\":\"CRON\",\"cronExpression\":\"0 0 8 ? * MON\",\"timezoneId\":\"GMT+7 Ha Noi\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("timezoneId")));
    }

    @Test
    void previewRejectsDailyIntervalInOtherTimezone() throws Exception {
        when(taskManagementUseCase.previewSchedule(any(), eq("America/New_York"), eq(5)))
                .thenThrow(new IllegalArgumentException(
                        "DAILY_TIME_INTERVAL chạy theo múi giờ server (UTC); dùng CRON nếu cần múi giờ khác"));

        mockMvc.perform(
                        post("/api/tasks/schedule-preview")
                                .with(as(JobPermissions.TASK_MANAGE))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
								{"triggerType":"DAILY_TIME_INTERVAL","startingDailyAt":"08:00:00",
								"endingDailyAt":"09:00:00","intervalInMinutes":30,"timezoneId":"America/New_York"}
								"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("múi giờ server")));
    }

    @Test
    void updateReturnsOverviewAndPassesCommand() throws Exception {
        UUID taskId = UUID.randomUUID();
        when(taskManagementUseCase.update(eq(taskId), any()))
                .thenReturn(overview(taskId, UUID.randomUUID(), TriggerState.PAUSED));

        mockMvc.perform(
                        put("/api/tasks/{id}", taskId)
                                .with(as(JobPermissions.TASK_MANAGE))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
								{"name":"daily-report","group":"reports","triggerType":"SIMPLE",
								"intervalInSeconds":60,"repeatCount":-1,"timezoneId":"UTC","priority":3,
								"description":"d"}
								"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(taskId.toString()))
                .andExpect(jsonPath("$.data.state").value("PAUSED"));

        verify(taskManagementUseCase)
                .update(
                        taskId,
                        new UpdateTaskCommand(
                                "daily-report", "reports", new TriggerDefinition.Simple(60, -1), "UTC", 3, "d"));
    }

    @Test
    void updateReturns404WhenTaskMissing() throws Exception {
        UUID taskId = UUID.randomUUID();
        when(taskManagementUseCase.update(eq(taskId), any())).thenThrow(new TaskNotFoundException(taskId));

        mockMvc.perform(put("/api/tasks/{id}", taskId)
                        .with(as(JobPermissions.TASK_MANAGE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"n\",\"group\":\"g\",\"triggerType\":\"CRON\","
                                + "\"cronExpression\":\"0 0 1 * * ?\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void updateReturns400WhenNameBlank() throws Exception {
        mockMvc.perform(put("/api/tasks/{id}", UUID.randomUUID())
                        .with(as(JobPermissions.TASK_MANAGE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\",\"group\":\"g\",\"triggerType\":\"CRON\","
                                + "\"cronExpression\":\"0 0 1 * * ?\"}"))
                .andExpect(status().isBadRequest());
        verify(taskManagementUseCase, org.mockito.Mockito.never()).update(any(), any());
    }
}
