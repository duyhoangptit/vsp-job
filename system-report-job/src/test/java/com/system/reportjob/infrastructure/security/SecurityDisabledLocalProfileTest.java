package com.system.reportjob.infrastructure.security;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.infrastructure.common.GlobalExceptionHandler;
import com.system.reportjob.presentation.controller.TaskController;
import com.system.reportjob.usecase.ports.in.TaskManagementUseCase;

// Giữ spring.application.name của profile test để logback context không bị đổi tên giữa các context test.
@WebMvcTest(
        value = TaskController.class,
        properties = {"app.security.enabled=false", "spring.application.name=system-report-job-test"})
@Import({SecurityConfig.class, GlobalExceptionHandler.class})
@ActiveProfiles("local")
class SecurityDisabledLocalProfileTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    TaskManagementUseCase taskManagementUseCase;

    @Test
    void searchWithoutTokenReturns200() throws Exception {
        when(taskManagementUseCase.searchOverview(any(), any(), any()))
                .thenReturn(new PageResult<>(List.of(), 0, 0, 0, 0));
        mockMvc.perform(get("/api/tasks/search")).andExpect(status().isOk());
    }
}
