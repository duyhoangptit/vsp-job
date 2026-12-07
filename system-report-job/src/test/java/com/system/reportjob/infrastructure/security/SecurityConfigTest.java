package com.system.reportjob.infrastructure.security;

import static com.system.reportjob.infrastructure.security.JobPermissions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;
import static org.springframework.http.HttpMethod.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.system.reportjob.domain.model.FireTimes;
import com.system.reportjob.domain.model.HistoryQuery;
import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.domain.model.ScheduledTask;
import com.system.reportjob.domain.model.TaskOverview;
import com.system.reportjob.domain.model.TriggerDefinition;
import com.system.reportjob.domain.model.TriggerState;
import com.system.reportjob.infrastructure.common.GlobalExceptionHandler;
import com.system.reportjob.presentation.controller.CompanyPgpKeyConfigController;
import com.system.reportjob.presentation.controller.JobDefinitionController;
import com.system.reportjob.presentation.controller.TaskController;
import com.system.reportjob.presentation.controller.TaskHistoryController;
import com.system.reportjob.usecase.ports.in.CompanyPgpKeyConfigUseCase;
import com.system.reportjob.usecase.ports.in.JobDefinitionUseCase;
import com.system.reportjob.usecase.ports.in.SchedulePreview;
import com.system.reportjob.usecase.ports.in.TaskHistoryQueryUseCase;
import com.system.reportjob.usecase.ports.in.TaskManagementUseCase;

@WebMvcTest({
    TaskController.class,
    TaskHistoryController.class,
    JobDefinitionController.class,
    CompanyPgpKeyConfigController.class
})
@Import({SecurityConfig.class, GlobalExceptionHandler.class})
@ActiveProfiles("test")
class SecurityConfigTest {

    static final String ID = UUID.randomUUID().toString();

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    JwtDecoder jwtDecoder;

    @MockitoBean
    TaskManagementUseCase taskManagementUseCase;

    @MockitoBean
    TaskHistoryQueryUseCase taskHistoryQueryUseCase;

    @MockitoBean
    JobDefinitionUseCase jobDefinitionUseCase;

    @MockitoBean
    CompanyPgpKeyConfigUseCase companyPgpKeyConfigUseCase;

    static Stream<Arguments> matrix() {
        return Stream.of(
                Arguments.of(GET, "/api/tasks/search", TASK_VIEW, 200),
                Arguments.of(GET, "/api/tasks/search", null, 403),
                Arguments.of(GET, "/api/task-history/search", TASK_VIEW, 200),
                Arguments.of(POST, "/api/tasks/trigger-now/" + ID, TASK_OPERATE, 200),
                Arguments.of(POST, "/api/tasks/trigger-now/" + ID, TASK_VIEW, 403),
                Arguments.of(PUT, "/api/tasks/pause/" + ID, TASK_OPERATE, 200),
                Arguments.of(PUT, "/api/tasks/resume/" + ID, TASK_OPERATE, 200),
                Arguments.of(PUT, "/api/tasks/pause/" + ID, TASK_MANAGE, 403),
                Arguments.of(PUT, "/api/tasks/" + ID, TASK_OPERATE, 403),
                Arguments.of(PUT, "/api/tasks/" + ID, TASK_VIEW, 403),
                Arguments.of(POST, "/api/tasks/start/" + ID, TASK_OPERATE, 200),
                Arguments.of(POST, "/api/tasks", TASK_VIEW, 403),
                Arguments.of(POST, "/api/tasks", TASK_OPERATE, 403),
                Arguments.of(DELETE, "/api/tasks/" + ID, TASK_OPERATE, 403),
                Arguments.of(DELETE, "/api/tasks/" + ID, TASK_MANAGE, 200),
                Arguments.of(DELETE, "/api/job-definitions/" + ID, TASK_MANAGE, 403),
                Arguments.of(DELETE, "/api/job-definitions/" + ID, DEFINITION_MANAGE, 200),
                Arguments.of(GET, "/api/job-definitions", TASK_MANAGE, 200),
                Arguments.of(GET, "/api/job-definitions", DEFINITION_MANAGE, 200),
                Arguments.of(GET, "/api/job-definitions/job-types", TASK_MANAGE, 200),
                Arguments.of(GET, "/api/job-definitions", TASK_VIEW, 403),
                Arguments.of(GET, "/api/company-pgp-key-configs", PGP_KEY_VIEW, 200),
                Arguments.of(DELETE, "/api/company-pgp-key-configs/ABC", PGP_KEY_VIEW, 403));
    }

    @ParameterizedTest
    @MethodSource("matrix")
    void permissionMatrix(HttpMethod method, String path, String perm, int expected) throws Exception {
        when(taskManagementUseCase.searchOverview(any(), any(), any()))
                .thenReturn(new PageResult<>(List.of(), 0, 0, 0, 0));
        when(taskHistoryQueryUseCase.search(any(HistoryQuery.class), any()))
                .thenReturn(new PageResult<>(List.of(), 0, 0, 0, 0));
        when(jobDefinitionUseCase.search(any(), any(), any())).thenReturn(new PageResult<>(List.of(), 0, 0, 0, 0));
        when(companyPgpKeyConfigUseCase.list()).thenReturn(List.of());

        mockMvc.perform(request(method, path).with(token(UUID.randomUUID().toString(), perm)))
                .andExpect(status().is(expected));
    }

    @ParameterizedTest
    @CsvSource({"job.task.manage,200", "job.task.operate,403", "job.task.view,403"})
    void schedulePreviewRequiresTaskManage(String perm, int expected) throws Exception {
        when(taskManagementUseCase.previewSchedule(any(), any(), anyInt()))
                .thenReturn(new SchedulePreview(List.of(), java.time.ZoneOffset.UTC));

        mockMvc.perform(request(POST, "/api/tasks/schedule-preview")
                        .with(token(UUID.randomUUID().toString(), perm))
                        .contentType("application/json")
                        .content("{\"triggerType\":\"SIMPLE\",\"intervalInSeconds\":60,\"repeatCount\":-1}"))
                .andExpect(status().is(expected));
    }

    // Ma trận gửi request không body; PUT /api/tasks/{id} cần body hợp lệ mới ra 200.
    @ParameterizedTest
    @CsvSource({"job.task.manage,200", "job.task.operate,403", "job.task.view,403"})
    void updateTaskRequiresTaskManage(String perm, int expected) throws Exception {
        when(taskManagementUseCase.update(any(), any())).thenReturn(overview());

        mockMvc.perform(request(PUT, "/api/tasks/" + ID)
                        .with(token(UUID.randomUUID().toString(), perm))
                        .contentType("application/json")
                        .content("{\"name\":\"n\",\"group\":\"g\",\"triggerType\":\"SIMPLE\","
                                + "\"intervalInSeconds\":60,\"repeatCount\":-1}"))
                .andExpect(status().is(expected));
    }

    private static TaskOverview overview() {
        UUID defId = UUID.randomUUID();
        return new TaskOverview(
                new ScheduledTask(
                        UUID.fromString(ID), "n", "g", defId, new TriggerDefinition.Simple(60, -1), "UTC", 5, null),
                new JobDefinition(defId, "ECHO", "{}", null),
                TriggerState.NORMAL,
                FireTimes.none(),
                null,
                null,
                null);
    }

    @Test
    void noTokenReturns401WithApiResponseBody() throws Exception {
        mockMvc.perform(request(GET, "/api/tasks/search"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void forbiddenBodyIs403ApiResponse() throws Exception {
        mockMvc.perform(request(DELETE, "/api/tasks/" + ID)
                        .with(token(UUID.randomUUID().toString(), TASK_VIEW)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.message").value("Không có quyền truy cập"));
    }

    @Test
    void nonUuidSubjectReturns401() throws Exception {
        Jwt jwt = Jwt.withTokenValue("t")
                .header("alg", "ES256")
                .subject("not-a-uuid")
                .claim("perms", List.of(TASK_VIEW))
                .build();
        when(jwtDecoder.decode("t")).thenReturn(jwt);

        mockMvc.perform(request(GET, "/api/tasks/search").header("Authorization", "Bearer t"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void undecodableTokenReturns401WithApiResponseBody() throws Exception {
        when(jwtDecoder.decode("garbage")).thenThrow(new BadJwtException("bad token"));

        mockMvc.perform(request(GET, "/api/tasks/search").header("Authorization", "Bearer garbage"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.message").value("Thiếu hoặc sai access token"));
    }

    @Test
    void unknownPathIsDenied() throws Exception {
        mockMvc.perform(request(GET, "/api/whatever")
                        .with(token(UUID.randomUUID().toString(), JobPermissions.ALL.toArray(String[]::new))))
                .andExpect(status().isForbidden());
    }

    @Test
    void actuatorHealthIsPublic() throws Exception {
        // Không có endpoint actuator trong slice test => 404 (không phải 401/403) chứng minh security cho qua.
        mockMvc.perform(request(GET, "/actuator/health")).andExpect(status().isNotFound());
    }

    @Test
    void apiDocsDeniedOutsideLocalProfile() throws Exception {
        mockMvc.perform(request(GET, "/v3/api-docs")).andExpect(status().isUnauthorized());
    }

    private static RequestPostProcessor token(String subject, String... perms) {
        List<GrantedAuthority> authorities = Stream.of(perms)
                .filter(p -> p != null)
                .<GrantedAuthority>map(SimpleGrantedAuthority::new)
                .toList();
        return jwt().jwt(j -> j.subject(subject)).authorities(authorities);
    }
}
