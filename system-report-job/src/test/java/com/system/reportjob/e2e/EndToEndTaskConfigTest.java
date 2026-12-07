package com.system.reportjob.e2e;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Cấu hình task đầu-cuối (security bật, JWT đủ quyền job.*): preview, tạo kèm definition mới, sửa task đang PAUSED. */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class EndToEndTaskConfigTest {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.quartz.job-store-type", () -> "jdbc");
    }

    MockMvc mockMvc;

    @Autowired
    void init(WebApplicationContext context) {
        // JWT có đủ quyền job.* đi qua SecurityConfig thật (create kèm newJobDefinition cần definition.manage)
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(get("/").with(jwt().jwt(j -> j.subject("11111111-2222-3333-4444-555555555555"))
                        .authorities(
                                new SimpleGrantedAuthority("job.task.view"),
                                new SimpleGrantedAuthority("job.task.operate"),
                                new SimpleGrantedAuthority("job.task.manage"),
                                new SimpleGrantedAuthority("job.definition.manage"))))
                .build();
    }

    @Autowired
    ObjectMapper objectMapper;

    private JsonNode json(String body) throws Exception {
        return objectMapper.readTree(body);
    }

    private static Instant instant(JsonNode n) {
        return n.isNumber()
                ? Instant.ofEpochMilli(Math.round(n.decimalValue().doubleValue() * 1000))
                : Instant.parse(n.asText());
    }

    @Test
    void createWithNewDefinitionPreviewAndUpdatePausedTask() throws Exception {
        mockMvc.perform(
                        post("/api/tasks/schedule-preview")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
								{"triggerType":"CRON","cronExpression":"0 0 8 ? * MON",
								"timezoneId":"Asia/Ho_Chi_Minh"}
								"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fireTimes", hasSize(5)))
                .andExpect(jsonPath("$.data.effectiveTimezoneId", is("Asia/Ho_Chi_Minh")));

        String created = mockMvc.perform(
                        post("/api/tasks")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
								{"name":"cfg-task","group":"e2e","triggerType":"CRON",
								"cronExpression":"0 0 8 ? * MON","timezoneId":"Asia/Ho_Chi_Minh",
								"newJobDefinition":{"jobType":"ECHO","expression":"{\\"msg\\":\\"cfg\\"}",
								"description":"cfg-def"},"startNow":true}
								"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scheduled", is(true)))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String taskId = json(created).path("data").path("task").path("id").asText();
        String definitionId = json(created).path("data").path("jobDefinitionId").asText();

        mockMvc.perform(get("/api/tasks/{id}", taskId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.task.state", is("NORMAL")));

        mockMvc.perform(put("/api/tasks/pause/{id}", taskId)).andExpect(status().isOk());
        mockMvc.perform(get("/api/tasks/{id}", taskId)).andExpect(jsonPath("$.data.task.state", is("PAUSED")));

        mockMvc.perform(
                        put("/api/tasks/{id}", taskId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
								{"name":"cfg-task","group":"e2e","triggerType":"CRON",
								"cronExpression":"0 0 9 ? * TUE","timezoneId":"Asia/Ho_Chi_Minh"}
								"""))
                .andExpect(status().isOk());

        String detail = mockMvc.perform(get("/api/tasks/{id}", taskId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.task.state", is("PAUSED")))
                .andExpect(jsonPath("$.data.task.cronExpression", is("0 0 9 ? * TUE")))
                .andReturn()
                .getResponse()
                .getContentAsString();
        var next = instant(json(detail).path("data").path("task").path("nextFireTime"))
                .atZone(VN);
        org.junit.jupiter.api.Assertions.assertEquals(DayOfWeek.TUESDAY, next.getDayOfWeek());
        org.junit.jupiter.api.Assertions.assertEquals(9, next.getHour());

        mockMvc.perform(get("/api/job-definitions").param("keyword", "cfg-def"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.data[?(@.id=='%s')].taskCount".formatted(definitionId))
                        .value(1));
    }

    @Test
    void jobTypesAreTheRealBeansWithJsonSamples() throws Exception {
        String body = mockMvc.perform(get("/api/job-definitions/job-types"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        List<String> types = new ArrayList<>();
        for (JsonNode item : json(body).path("data")) {
            types.add(item.path("jobType").asText());
            objectMapper.readTree(item.path("sampleExpression").asText());
        }
        org.junit.jupiter.api.Assertions.assertEquals(
                List.of("BANKING_EOD", "BANK_SALARY_PAYROLL", "ECHO", "EXPORT_USERS", "HTTP_CALL"),
                types.stream().sorted().toList());
    }

    @Test
    void dailyTimeIntervalPreviewInOtherZoneIsRejected() throws Exception {
        String other = ZoneId.systemDefault().getId().equals("America/New_York") ? "Asia/Tokyo" : "America/New_York";
        mockMvc.perform(post("/api/tasks/schedule-preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                """
								{"triggerType":"DAILY_TIME_INTERVAL","intervalInMinutes":30,
								"startingDailyAt":"08:00:00","endingDailyAt":"17:00:00","timezoneId":"%s"}
								"""
                                        .formatted(other)))
                .andExpect(status().isBadRequest());
    }
}
