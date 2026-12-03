package com.system.reportjob.infrastructure.security;

import static org.springframework.http.HttpMethod.GET;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.system.reportjob.infrastructure.common.GlobalExceptionHandler;
import com.system.reportjob.presentation.controller.TaskController;
import com.system.reportjob.usecase.ports.in.TaskManagementUseCase;

// Giữ spring.application.name của profile test để logback context không bị đổi tên giữa các context test.
@WebMvcTest(value = TaskController.class, properties = "spring.application.name=system-report-job-test")
@Import({SecurityConfig.class, GlobalExceptionHandler.class})
@ActiveProfiles("local")
class SecurityLocalProfileApiDocsTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    JwtDecoder jwtDecoder;

    @MockitoBean
    TaskManagementUseCase taskManagementUseCase;

    @Test
    void apiDocsNotBlockedBySecurityInLocalProfile() throws Exception {
        // Không có springdoc trong slice => 404, nghĩa là security đã cho qua (không phải 401/403).
        mockMvc.perform(request(GET, "/v3/api-docs")).andExpect(status().isNotFound());
    }
}
