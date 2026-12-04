package com.system.reportjob.infrastructure.jobactions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.support.TaskExecutorAdapter;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.JobResult;
import com.system.reportjob.infrastructure.jobactions.batch.httpbatch.HttpCallJobAction;
import com.system.reportjob.shared.common.ErrorDetails;

class HttpCallJobActionTest {

    private HttpCallJobAction newAction(RestClient.Builder builder) {
        return new HttpCallJobAction(
                builder,
                new ObjectMapper(),
                new TaskExecutorAdapter(Executors.newVirtualThreadPerTaskExecutor()),
                Duration.ofSeconds(30));
    }

    @Test
    void callsConfiguredHttpEndpoint() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://example.test/ping"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("ok", MediaType.TEXT_PLAIN));
        JobDefinition definition = new JobDefinition(
                UUID.randomUUID(), "HTTP_CALL", "{\"url\":\"http://example.test/ping\",\"method\":\"POST\"}", null);

        newAction(builder).execute(definition);

        server.verify();
    }

    @Test
    void summaryHasStatusMethodHostAndBytesButNoBody() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://api.example.vn/path?q=1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"secret\":\"x\"}", MediaType.APPLICATION_JSON));
        JobDefinition definition = new JobDefinition(
                UUID.randomUUID(),
                "HTTP_CALL",
                "{\"url\":\"https://api.example.vn/path?q=1\",\"method\":\"GET\"}",
                null);

        JobResult result = newAction(builder).execute(definition);

        assertThat(result.outcome()).isEqualTo(JobResult.Outcome.SUCCEEDED);
        assertThat(result.summary())
                .isEqualTo(Map.of("httpStatus", 200, "method", "GET", "host", "api.example.vn", "responseBytes", 14));
        assertThat(result.summary().toString()).doesNotContain("secret");
    }

    @Test
    void nonSuccessStatusThrows() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://example.test/boom")).andRespond(withServerError());
        JobDefinition definition = new JobDefinition(
                UUID.randomUUID(), "HTTP_CALL", "{\"url\":\"http://example.test/boom\",\"method\":\"GET\"}", null);

        assertThatThrownBy(() -> newAction(builder).execute(definition)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void matchesOnlyHttpCallJobType() {
        HttpCallJobAction action = newAction(RestClient.builder());

        assertThat(action.matches("HTTP_CALL")).isTrue();
        assertThat(action.matches("ECHO")).isFalse();
    }

    @Test
    void failsFastInsteadOfBlockingForeverWhenActionExceedsTimeout() {
        // Executor trả về future không bao giờ hoàn tất -> mô phỏng endpoint treo.
        AsyncTaskExecutor hangingExecutor = new AsyncTaskExecutor() {
            @Override
            public void execute(Runnable task) {
                // không chạy gì cả
            }

            @Override
            public Future<?> submit(Runnable task) {
                return new CompletableFuture<>();
            }

            @Override
            public <T> Future<T> submit(Callable<T> task) {
                return new CompletableFuture<>();
            }
        };
        HttpCallJobAction action = new HttpCallJobAction(
                RestClient.builder(), new ObjectMapper(), hangingExecutor, Duration.ofMillis(100));
        JobDefinition definition = new JobDefinition(
                UUID.randomUUID(), "HTTP_CALL", "{\"url\":\"http://example.test/hang\",\"method\":\"GET\"}", null);

        long start = System.nanoTime();
        assertThatThrownBy(() -> action.execute(definition))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("quá thời gian chờ");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    }

    private static final String SENSITIVE_BODY = "{\"customer\":\"Nguyen Van A\",\"phone\":\"0901234567\"}";

    private static Throwable failureOf(HttpCallJobAction action, JobDefinition definition) {
        try {
            action.execute(definition);
        } catch (RuntimeException e) {
            return e;
        }
        throw new AssertionError("Phải ném lỗi");
    }

    private static JobDefinition getDefinition(String url) {
        return new JobDefinition(UUID.randomUUID(), "HTTP_CALL", "{\"url\":\"" + url + "\",\"method\":\"GET\"}", null);
    }

    @Test
    void clientErrorBodyNeverReachesExceptionMessageOrStackTrace() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://api.example.vn/customers?token=s3cr3t"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(SENSITIVE_BODY));

        Throwable thrown =
                failureOf(newAction(builder), getDefinition("https://api.example.vn/customers?token=s3cr3t"));

        String trace = ErrorDetails.stackTrace(thrown, 64 * 1024);
        assertThat(trace).doesNotContain("0901234567").doesNotContain("Nguyen Van A");
        assertThat(trace).doesNotContain("s3cr3t").doesNotContain("/customers");
        assertThat(ErrorDetails.rootCause(thrown).getMessage()).isEqualTo("HTTP 400 từ api.example.vn");
    }

    @Test
    void serverErrorBodyNeverReachesExceptionMessageOrStackTrace() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://api.example.vn/customers"))
                .andRespond(withServerError()
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(SENSITIVE_BODY));

        Throwable thrown = failureOf(newAction(builder), getDefinition("https://api.example.vn/customers"));

        String trace = ErrorDetails.stackTrace(thrown, 64 * 1024);
        assertThat(trace).doesNotContain("0901234567").doesNotContain("Nguyen Van A");
        assertThat(ErrorDetails.rootCause(thrown).getMessage()).isEqualTo("HTTP 500 từ api.example.vn");
    }

    @Test
    void ioErrorKeepsOnlyHostAndExceptionTypeNotUrlPathOrQuery() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://api.example.vn/secret-path?token=s3cr3t"))
                .andRespond(withException(new IOException("Connection reset for /secret-path?token=s3cr3t")));

        Throwable thrown =
                failureOf(newAction(builder), getDefinition("https://api.example.vn/secret-path?token=s3cr3t"));

        String trace = ErrorDetails.stackTrace(thrown, 64 * 1024);
        assertThat(trace).doesNotContain("s3cr3t").doesNotContain("secret-path");
        assertThat(ErrorDetails.rootCause(thrown).getMessage())
                .contains("api.example.vn")
                .contains("ResourceAccessException");
    }

    @Test
    void urlWithSpaceIsEncodedInsteadOfRejected() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://example.test/bao%20cao")).andRespond(withSuccess());

        JobResult result = newAction(builder).execute(getDefinition("http://example.test/bao cao"));

        server.verify();
        assertThat(result.summary()).containsEntry("host", "example.test");
    }
}
