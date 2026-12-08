package com.system.reportjob.infrastructure.security;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.JobDefinitionSummary;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.domain.model.ScheduledTask;
import com.system.reportjob.domain.model.TriggerDefinition;
import com.system.reportjob.infrastructure.common.GlobalExceptionHandler;
import com.system.reportjob.presentation.controller.JobDefinitionController;
import com.system.reportjob.presentation.controller.TaskController;
import com.system.reportjob.usecase.ports.in.CreateTaskResult;
import com.system.reportjob.usecase.ports.in.JobDefinitionUseCase;
import com.system.reportjob.usecase.ports.in.TaskManagementUseCase;

/** Tắt bảo mật (profile local): anonymous mang đủ job.* phải qua được các kiểm tra CurrentActor.has trong controller. */
@WebMvcTest(
        value = {TaskController.class, JobDefinitionController.class},
        properties = {"app.security.enabled=false", "spring.application.name=system-report-job-test"})
@Import({SecurityConfig.class, GlobalExceptionHandler.class})
@ActiveProfiles("local")
class SecurityDisabledDefinitionAccessTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    TaskManagementUseCase taskManagementUseCase;

    @MockitoBean
    JobDefinitionUseCase jobDefinitionUseCase;

    @Test
    void createWithNewDefinitionReturns200() throws Exception {
        UUID defId = UUID.randomUUID();
        ScheduledTask task = new ScheduledTask(
                UUID.randomUUID(), "n", "g", defId, new TriggerDefinition.Cron("0 0 1 * * ?"), "UTC", 5, null);
        when(taskManagementUseCase.create(any())).thenReturn(new CreateTaskResult(task, true, null));

        mockMvc.perform(
                        post("/api/tasks")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
								{"name":"n","group":"g","triggerType":"CRON","cronExpression":"0 0 1 * * ?",
								"newJobDefinition":{"jobType":"HTTP_CALL","expression":"{}"}}
								"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.jobDefinitionId").value(defId.toString()));
    }

    @Test
    void definitionListRevealsExpression() throws Exception {
        var summary = new JobDefinitionSummary(new JobDefinition(UUID.randomUUID(), "ECHO", "{\"a\":1}", "d"), 1);
        when(jobDefinitionUseCase.search(any(), any(), any()))
                .thenReturn(new PageResult<>(List.of(summary), 0, 20, 1, 1));

        mockMvc.perform(get("/api/job-definitions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.data[0].expression").value("{\"a\":1}"));
    }
}
