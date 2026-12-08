package com.system.reportjob.infrastructure.web.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

import com.system.reportjob.domain.exception.JobDefinitionInUseException;
import com.system.reportjob.domain.exception.JobDefinitionNotFoundException;
import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.JobDefinitionSummary;
import com.system.reportjob.domain.model.JobTypeInfo;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.infrastructure.common.GlobalExceptionHandler;
import com.system.reportjob.infrastructure.security.JobPermissions;
import com.system.reportjob.infrastructure.security.SecurityConfig;
import com.system.reportjob.presentation.controller.JobDefinitionController;
import com.system.reportjob.usecase.ports.in.JobDefinitionUseCase;

@WebMvcTest(JobDefinitionController.class)
@Import({SecurityConfig.class, GlobalExceptionHandler.class})
@ActiveProfiles("test")
class JobDefinitionControllerTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    JwtDecoder jwtDecoder;

    static RequestPostProcessor as(String... perms) {
        return jwt().jwt(j -> j.subject(UUID.randomUUID().toString()))
                .authorities(java.util.Arrays.stream(perms)
                        .map(SimpleGrantedAuthority::new)
                        .toArray(SimpleGrantedAuthority[]::new));
    }

    @MockitoBean
    JobDefinitionUseCase jobDefinitionUseCase;

    @Test
    void putCallsUpdateNotDelete() throws Exception {
        UUID id = UUID.randomUUID();
        when(jobDefinitionUseCase.update(eq(id), any())).thenReturn(new JobDefinition(id, "ECHO", "{}", "updated"));

        mockMvc.perform(put("/api/job-definitions/{id}", id)
                        .with(as(JobPermissions.DEFINITION_MANAGE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jobType\":\"ECHO\",\"expression\":\"{}\",\"description\":\"updated\"}"))
                .andExpect(status().isOk());

        verify(jobDefinitionUseCase).update(eq(id), any());
        verify(jobDefinitionUseCase, never()).delete(any());
    }

    @Test
    void createReturnsOk() throws Exception {
        when(jobDefinitionUseCase.create(any()))
                .thenReturn(new JobDefinition(UUID.randomUUID(), "HTTP_CALL", "{}", null));

        mockMvc.perform(post("/api/job-definitions")
                        .with(as(JobPermissions.DEFINITION_MANAGE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jobType\":\"HTTP_CALL\",\"expression\":\"{}\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void deleteReturns409WhenJobDefinitionStillReferenced() throws Exception {
        UUID id = UUID.randomUUID();
        doThrow(new JobDefinitionInUseException(id)).when(jobDefinitionUseCase).delete(id);

        mockMvc.perform(delete("/api/job-definitions/{id}", id).with(as(JobPermissions.DEFINITION_MANAGE)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString(id.toString())));
    }

    @Test
    void deleteReturnsOk() throws Exception {
        mockMvc.perform(delete("/api/job-definitions/{id}", UUID.randomUUID())
                        .with(as(JobPermissions.DEFINITION_MANAGE)))
                .andExpect(status().isOk());

        verify(jobDefinitionUseCase).delete(any());
    }

    private PageResult<JobDefinitionSummary> onePage() {
        var summary =
                new JobDefinitionSummary(new JobDefinition(UUID.randomUUID(), "HTTP_CALL", "{\"url\":\"x\"}", "d"), 4);
        return new PageResult<>(java.util.List.of(summary), 0, 20, 1, 1);
    }

    @Test
    void listHidesExpressionWithoutDefinitionManage() throws Exception {
        when(jobDefinitionUseCase.search(any(), any(), any())).thenReturn(onePage());

        mockMvc.perform(get("/api/job-definitions").with(as(JobPermissions.TASK_MANAGE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.data[0].expression").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.data[0].taskCount").value(4))
                .andExpect(jsonPath("$.data.data[0].jobType").value("HTTP_CALL"));
    }

    @Test
    void listShowsExpressionWithDefinitionManage() throws Exception {
        when(jobDefinitionUseCase.search(eq("k"), eq("HTTP_CALL"), any())).thenReturn(onePage());

        mockMvc.perform(get("/api/job-definitions")
                        .param("keyword", "k")
                        .param("jobType", "HTTP_CALL")
                        .with(as(JobPermissions.DEFINITION_MANAGE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.data[0].expression").value("{\"url\":\"x\"}"));
    }

    @Test
    void getReturnsItemAndUnknownReturns404() throws Exception {
        UUID id = UUID.randomUUID();
        when(jobDefinitionUseCase.get(id))
                .thenReturn(new JobDefinitionSummary(new JobDefinition(id, "ECHO", "{}", null), 0));
        mockMvc.perform(get("/api/job-definitions/{id}", id).with(as(JobPermissions.TASK_MANAGE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(id.toString()))
                .andExpect(jsonPath("$.data.expression").value(org.hamcrest.Matchers.nullValue()));

        UUID missing = UUID.randomUUID();
        when(jobDefinitionUseCase.get(missing)).thenThrow(new JobDefinitionNotFoundException(missing));
        mockMvc.perform(get("/api/job-definitions/{id}", missing).with(as(JobPermissions.TASK_MANAGE)))
                .andExpect(status().isNotFound());
    }

    @Test
    void jobTypesIsNotMistakenForAnId() throws Exception {
        when(jobDefinitionUseCase.jobTypes()).thenReturn(java.util.List.of(new JobTypeInfo("ECHO", "{}")));

        mockMvc.perform(get("/api/job-definitions/job-types").with(as(JobPermissions.TASK_MANAGE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].jobType").value("ECHO"))
                .andExpect(jsonPath("$.data[0].sampleExpression").value("{}"));
    }
}
