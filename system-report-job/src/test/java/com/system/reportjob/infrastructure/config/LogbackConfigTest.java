package com.system.reportjob.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.logging.LoggingInitializationContext;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.env.MockEnvironment;

/**
 * logback-spring.xml theo devops/standards: {@code container} → JSON logstash (message đã che, có MDC
 * {@code traceId}); còn lại → text có {@code [trace=...]}.
 */
@ExtendWith(OutputCaptureExtension.class)
class LogbackConfigTest {

    private static final String PROBE = "com.system.reportjob.Probe";
    private static final String TRACE_ID = "0af7651916cd43dd8448eb211c80319c";

    private void initWithProfiles(String... profiles) {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles(profiles);
        env.setProperty(
                "logging.structured.json.customizer",
                "com.system.reportjob.shared.common.logging.MaskingJsonMembersCustomizer");
        LoggingSystem system = LoggingSystem.get(getClass().getClassLoader());
        system.cleanUp();
        system.beforeInitialize();
        system.initialize(new LoggingInitializationContext(env), "classpath:logback-spring.xml", null);
    }

    @AfterEach
    void restore() {
        MDC.clear();
        initWithProfiles("test"); // back to text for later tests in the same JVM
    }

    private static String line(CapturedOutput output, String marker) {
        return output.getOut()
                .lines()
                .filter(l -> l.contains(marker))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void defaultAndLocalProfilesLogTextWithTraceId(CapturedOutput output) {
        initWithProfiles();
        MDC.put("traceId", TRACE_ID);
        LoggerFactory.getLogger(PROBE).info("text-probe");
        initWithProfiles("local");
        LoggerFactory.getLogger(PROBE).info("local-probe");

        assertThat(line(output, "text-probe"))
                .doesNotStartWith("{")
                .contains("INFO")
                .contains("[trace=" + TRACE_ID + "]");
        assertThat(line(output, "local-probe")).doesNotStartWith("{");
    }

    @Test
    void containerLogsLogstashJsonWithTraceId(CapturedOutput output) {
        initWithProfiles("container");
        MDC.put("traceId", TRACE_ID);
        LoggerFactory.getLogger(PROBE).info("json-probe");

        assertThat(line(output, "json-probe"))
                .startsWith("{")
                .contains("\"level\":\"INFO\"")
                .contains("\"logger_name\":\"" + PROBE + "\"")
                .contains("\"message\":\"json-probe\"")
                .contains("\"traceId\":\"" + TRACE_ID + "\"")
                .contains("\"@timestamp\"");
    }

    @Test
    void localPlusContainerIsStillJson(CapturedOutput output) {
        initWithProfiles("local", "container");
        LoggerFactory.getLogger(PROBE).info("both-probe");

        assertThat(line(output, "both-probe")).startsWith("{");
    }

    @Test
    void jsonMasksSensitiveValuesInMessage(CapturedOutput output) {
        initWithProfiles("container");
        LoggerFactory.getLogger(PROBE).info("secret-json-probe password=hunter2");

        assertThat(line(output, "secret-json-probe")).doesNotContain("hunter2").contains("password=***");
    }

    @Test
    void textMasksSensitiveValuesInMessage(CapturedOutput output) {
        initWithProfiles();
        LoggerFactory.getLogger(PROBE).info("secret-text-probe password=hunter2");

        assertThat(line(output, "secret-text-probe")).doesNotContain("hunter2").contains("password=***");
    }

    @Test
    void noisyLoggersAreCappedAtWarn(CapturedOutput output) {
        initWithProfiles("container");
        LoggerFactory.getLogger("org.apache.kafka.clients.Probe").info("kafka-info-probe");
        LoggerFactory.getLogger("org.apache.kafka.clients.Probe").warn("kafka-warn-probe");

        assertThat(output.getOut()).doesNotContain("kafka-info-probe").contains("kafka-warn-probe");
    }
}
