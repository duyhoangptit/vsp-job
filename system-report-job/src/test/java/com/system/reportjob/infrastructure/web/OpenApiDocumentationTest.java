package com.system.reportjob.infrastructure.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Verify springdoc-openapi thực sự sinh được OpenAPI doc và phục vụ Swagger UI cho toàn bộ
 * controller REST hiện có (Task, JobDefinition, TaskHistory) — bắt lỗi cấu hình/annotation sai
 * sớm thay vì chỉ phát hiện khi mở tay Swagger UI.
 */
@SpringBootTest
@AutoConfigureMockMvc(addFilters = false)
@ActiveProfiles("test")
@Testcontainers
class OpenApiDocumentationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    MockMvc mockMvc;

    @Test
    void openApiDocListsEveryControllerGroup() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/tasks']").exists())
                .andExpect(jsonPath("$.paths['/api/job-definitions']").exists())
                .andExpect(jsonPath("$.paths['/api/task-history/search']").exists())
                .andExpect(jsonPath("$.paths['/api/task-history/{id}']").exists())
                .andExpect(jsonPath("$.paths['/api/tasks/{id}']").exists())
                .andExpect(jsonPath("$.paths['/api/tasks/search']").exists());
    }

    @Test
    void localTimeFieldsAreDocumentedAsTimeStrings() throws Exception {
        String schema = "$.components.schemas.TaskOverviewResponse.properties.";
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(schema + "startingDailyAt.type").value("string"))
                .andExpect(jsonPath(schema + "startingDailyAt.format").value("time"))
                .andExpect(jsonPath(schema + "endingDailyAt.type").value("string"))
                .andExpect(jsonPath(schema + "endingDailyAt.format").value("time"));
    }

    @Test
    void swaggerUiIsServed() throws Exception {
        mockMvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
    }

    /**
     * Opt-in: {@code mvn test -Dtest=OpenApiDocumentationTest -Dopenapi.dump=<đường dẫn file>} ghi
     * {@code /v3/api-docs} ra file (frontend sinh client từ đó). Không đặt property thì bỏ qua.
     */
    @Test
    @EnabledIfSystemProperty(named = "openapi.dump", matches = ".+")
    void dumpOpenApiDocument() throws Exception {
        String body = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        Path target = Path.of(System.getProperty("openapi.dump"));
        Files.createDirectories(target.toAbsolutePath().getParent());
        Files.writeString(
                target,
                new ObjectMapper()
                                .writerWithDefaultPrettyPrinter()
                                .writeValueAsString(new ObjectMapper().readTree(body))
                        + "\n");
    }
}
