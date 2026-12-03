package com.system.reportjob.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.system.reportjob.usecase.ports.out.JobActionExecutorPort;
import com.system.reportjob.usecase.ports.out.JobDefinitionRepositoryPort;
import com.system.reportjob.usecase.ports.out.SchedulerGatewayPort;
import com.system.reportjob.usecase.ports.out.TaskExecutionHistoryRepositoryPort;
import com.system.reportjob.usecase.ports.out.TaskRepositoryPort;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class FlywayMigrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    // Ports with no adapter implementation yet (added in Tasks 10-12/15/17) — mocked here so the
    // full Spring context can boot this early in the plan.
    @MockitoBean
    TaskRepositoryPort taskRepositoryPort;

    @MockitoBean
    JobDefinitionRepositoryPort jobDefinitionRepositoryPort;

    @MockitoBean
    TaskExecutionHistoryRepositoryPort taskExecutionHistoryRepositoryPort;

    @MockitoBean
    SchedulerGatewayPort schedulerGatewayPort;

    @MockitoBean
    JobActionExecutorPort jobActionExecutorPort;

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    DataSource dataSource;

    @Test
    void migratesAllExpectedTables() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            assertThat(tableExists(metaData, "tasks")).isTrue();
            assertThat(tableExists(metaData, "job_definitions")).isTrue();
            assertThat(tableExists(metaData, "task_execution_history")).isTrue();
            assertThat(tableExists(metaData, "qrtz_job_details")).isTrue();
            assertThat(tableExists(metaData, "users")).isTrue();
            assertThat(tableExists(metaData, "user_exports")).isTrue();
            assertThat(tableExists(metaData, "batch_job_instance")).isTrue();
        }
    }

    @Test
    void v13BackfillsStatusAndEnforcesChecks() throws Exception {
        String schema = "v13_check";
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .schemas(schema)
                .defaultSchema(schema)
                .locations("classpath:db/migration")
                .target("12")
                .load()
                .migrate();

        try (Connection c = DriverManager.getConnection(
                        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                Statement st = c.createStatement()) {
            st.execute("SET search_path TO " + schema);
            st.execute(
                    "INSERT INTO job_definitions (id, job_type) VALUES ('00000000-0000-0000-0000-0000000000a1', 'ECHO')");
            st.execute(
                    "INSERT INTO tasks (id, name, task_group, job_definition_id, trigger_type, interval_in_seconds, repeat_count)"
                            + " VALUES ('00000000-0000-0000-0000-0000000000b1', 'legacy', 'g',"
                            + " '00000000-0000-0000-0000-0000000000a1', 'SIMPLE', 60, 0)");
            st.execute(
                    "INSERT INTO task_execution_history (id, task_id, task_name, exception_message) VALUES"
                            + " ('00000000-0000-0000-0000-0000000000c1', '00000000-0000-0000-0000-0000000000b1', 'legacy', 'boom'),"
                            + " ('00000000-0000-0000-0000-0000000000c2', '00000000-0000-0000-0000-0000000000b1', 'legacy', NULL)");
        }

        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .schemas(schema)
                .defaultSchema(schema)
                .locations("classpath:db/migration")
                .load()
                .migrate();

        try (Connection c = DriverManager.getConnection(
                        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                Statement st = c.createStatement()) {
            st.execute("SET search_path TO " + schema);
            assertThat(statusOf(st, "00000000-0000-0000-0000-0000000000c1")).isEqualTo("FAILED|SCHEDULED");
            assertThat(statusOf(st, "00000000-0000-0000-0000-0000000000c2")).isEqualTo("SUCCEEDED|SCHEDULED");
            assertThatThrownBy(
                            () -> st.execute(
                                    "INSERT INTO task_execution_history (id, task_id, task_name, status) VALUES"
                                            + " (gen_random_uuid(), '00000000-0000-0000-0000-0000000000b1', 'legacy', 'BOGUS')"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("ck_task_execution_history_status");
        }
    }

    private String statusOf(Statement st, String id) throws SQLException {
        try (ResultSet rs =
                st.executeQuery("SELECT status, trigger_source FROM task_execution_history WHERE id = '" + id + "'")) {
            rs.next();
            return rs.getString(1) + "|" + rs.getString(2);
        }
    }

    private boolean tableExists(DatabaseMetaData metaData, String tableName) throws Exception {
        try (ResultSet rs = metaData.getTables(null, null, tableName, null)) {
            return rs.next();
        }
    }
}
