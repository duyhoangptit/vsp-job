package com.system.reportjob.e2e;

import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.is;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.fasterxml.jackson.databind.ObjectMapper;

/** Bảo mật BẬT (filters mặc định): JWT thật đi qua SecurityConfig, actor lấy từ sub. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class EndToEndManualTriggerTest {

    private static final UUID ACTOR = UUID.fromString("11111111-2222-3333-4444-555555555555");

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.quartz.job-store-type", () -> "jdbc");
    }

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    private static JwtRequestPostProcessor actorJwt() {
        return jwt().jwt(j -> j.subject(ACTOR.toString()))
                .authorities(
                        new org.springframework.security.core.authority.SimpleGrantedAuthority("job.task.view"),
                        new org.springframework.security.core.authority.SimpleGrantedAuthority("job.task.operate"),
                        new org.springframework.security.core.authority.SimpleGrantedAuthority("job.task.manage"),
                        new org.springframework.security.core.authority.SimpleGrantedAuthority(
                                "job.definition.manage"));
    }

    @Test
    void manualTriggerShowsUpAsSucceededRunWithActor() throws Exception {
        String definitionBody = mockMvc.perform(post("/api/job-definitions")
                        .with(actorJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jobType\":\"ECHO\",\"expression\":\"{\\\"msg\\\":\\\"manual\\\"}\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String definitionId =
                objectMapper.readTree(definitionBody).path("data").path("id").asText();

        String taskBody = mockMvc.perform(post("/api/tasks")
                        .with(actorJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                """
								{"name":"manual-task","group":"e2e","jobDefinitionId":"%s",
								"triggerType":"CRON","cronExpression":"0 0 0 1 1 ? 2099"}
								"""
                                        .formatted(definitionId)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String taskId = objectMapper
                .readTree(taskBody)
                .path("data")
                .path("task")
                .path("id")
                .asText();

        mockMvc.perform(post("/api/tasks/start/{id}", taskId).with(actorJwt())).andExpect(status().isOk());
        mockMvc.perform(post("/api/tasks/trigger-now/{id}", taskId).with(actorJwt()))
                .andExpect(status().isOk());

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> mockMvc.perform(
                        get("/api/task-history/search").with(actorJwt()).param("taskId", taskId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.data.length()", is(1)))
                .andExpect(jsonPath("$.data.data[0].status", is("SUCCEEDED")))
                .andExpect(jsonPath("$.data.data[0].triggerSource", is("MANUAL")))
                .andExpect(jsonPath("$.data.data[0].triggeredBy", is(ACTOR.toString()))));

        mockMvc.perform(get("/api/tasks/{id}", taskId).with(actorJwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.task.lastRun.status", is("SUCCEEDED")));
    }
}
