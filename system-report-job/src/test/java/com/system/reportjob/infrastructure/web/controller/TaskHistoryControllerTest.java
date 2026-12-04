package com.system.reportjob.infrastructure.web.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.system.reportjob.domain.exception.ExecutionNotFoundException;
import com.system.reportjob.domain.model.ExecutionStatus;
import com.system.reportjob.domain.model.HistoryQuery;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.domain.model.TaskExecutionRecord;
import com.system.reportjob.domain.model.TriggerSource;
import com.system.reportjob.infrastructure.common.GlobalExceptionHandler;
import com.system.reportjob.infrastructure.security.JobPermissions;
import com.system.reportjob.infrastructure.security.SecurityConfig;
import com.system.reportjob.presentation.controller.TaskHistoryController;
import com.system.reportjob.usecase.ports.in.TaskHistoryQueryUseCase;

@WebMvcTest(TaskHistoryController.class)
@Import({SecurityConfig.class, GlobalExceptionHandler.class})
@ActiveProfiles("test")
class TaskHistoryControllerTest {

    static final UUID ACTOR = UUID.randomUUID();

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    JwtDecoder jwtDecoder;

    @MockitoBean
    TaskHistoryQueryUseCase taskHistoryQueryUseCase;

    static RequestPostProcessor viewer() {
        return jwt().jwt(j -> j.subject(ACTOR.toString()))
                .authorities(new SimpleGrantedAuthority(JobPermissions.TASK_VIEW));
    }

    @Test
    void searchReturnsOk() throws Exception {
        when(taskHistoryQueryUseCase.search(any(HistoryQuery.class), any()))
                .thenReturn(new PageResult<>(List.of(), 0, 20, 0, 0));

        mockMvc.perform(get("/api/task-history/search").with(viewer())).andExpect(status().isOk());
    }

    @Test
    void historySearchPassesAllFilters() throws Exception {
        UUID taskId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        TaskExecutionRecord record = new TaskExecutionRecord(
                runId,
                taskId,
                "daily-report",
                Instant.parse("2026-12-03T01:00:00Z"),
                Instant.parse("2026-12-03T01:00:03Z"),
                ExecutionStatus.FAILED,
                TriggerSource.MANUAL,
                ACTOR,
                null,
                null,
                "boom",
                null,
                "java.lang.IllegalStateException",
                "stack");
        when(taskHistoryQueryUseCase.search(any(HistoryQuery.class), any()))
                .thenReturn(new PageResult<>(List.of(record), 0, 20, 1, 1));

        mockMvc.perform(get("/api/task-history/search")
                        .param("taskId", taskId.toString())
                        .param("taskName", "daily")
                        .param("status", "FAILED")
                        .param("triggerSource", "MANUAL")
                        .param("from", "2026-12-01T00:00:00Z")
                        .param("to", "2026-12-04T00:00:00Z")
                        .with(viewer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.data[0].status").value("FAILED"))
                .andExpect(jsonPath("$.data.data[0].triggerSource").value("MANUAL"))
                .andExpect(jsonPath("$.data.data[0].triggeredBy").value(ACTOR.toString()))
                .andExpect(jsonPath("$.data.data[0].durationMs").value(3000))
                .andExpect(jsonPath("$.data.data[0].message").value("boom"));

        ArgumentCaptor<HistoryQuery> captor = ArgumentCaptor.forClass(HistoryQuery.class);
        verify(taskHistoryQueryUseCase).search(captor.capture(), any());
        org.assertj.core.api.Assertions.assertThat(captor.getValue())
                .isEqualTo(new HistoryQuery(
                        taskId,
                        "daily",
                        ExecutionStatus.FAILED,
                        TriggerSource.MANUAL,
                        Instant.parse("2026-12-01T00:00:00Z"),
                        Instant.parse("2026-12-04T00:00:00Z")));
    }

    @Test
    void historyDetailReturnsSummaryAndError() throws Exception {
        UUID runId = UUID.randomUUID();
        TaskExecutionRecord record = new TaskExecutionRecord(
                runId,
                UUID.randomUUID(),
                "daily-report",
                Instant.parse("2026-12-03T01:00:00Z"),
                Instant.parse("2026-12-03T01:00:03Z"),
                ExecutionStatus.FAILED,
                TriggerSource.SCHEDULED,
                null,
                "req-1",
                "node-1",
                "boom",
                Map.of("rows", 5),
                "java.lang.IllegalStateException",
                "stack");
        when(taskHistoryQueryUseCase.getById(runId)).thenReturn(record);

        mockMvc.perform(get("/api/task-history/{id}", runId).with(viewer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(runId.toString()))
                .andExpect(jsonPath("$.data.requestId").value("req-1"))
                .andExpect(jsonPath("$.data.instanceId").value("node-1"))
                .andExpect(jsonPath("$.data.resultSummary.rows").value(5))
                .andExpect(jsonPath("$.data.errorType").value("java.lang.IllegalStateException"))
                .andExpect(jsonPath("$.data.errorDetail").value("stack"));
    }

    @Test
    void historyDetailNotFoundReturns404() throws Exception {
        UUID runId = UUID.randomUUID();
        when(taskHistoryQueryUseCase.getById(eq(runId))).thenThrow(new ExecutionNotFoundException(runId));

        mockMvc.perform(get("/api/task-history/{id}", runId).with(viewer()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false));
    }
}
