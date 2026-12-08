package com.system.reportjob.infrastructure.jobactions.batch.httpbatch;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.JobResult;
import com.system.reportjob.infrastructure.jobactions.JobAction;

@Component
public class HttpCallJobAction implements JobAction {

    private static final Logger log = LoggerFactory.getLogger(HttpCallJobAction.class);

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final AsyncTaskExecutor jobActionTaskExecutor;
    private final Duration executionTimeout;

    public HttpCallJobAction(
            RestClient.Builder restClientBuilder,
            ObjectMapper objectMapper,
            @Qualifier("jobActionTaskExecutor") AsyncTaskExecutor jobActionTaskExecutor,
            @Value("${app.job-action.execution-timeout:30s}") Duration executionTimeout) {
        this.restClient = restClientBuilder.build();
        this.objectMapper = objectMapper;
        this.jobActionTaskExecutor = jobActionTaskExecutor;
        this.executionTimeout = executionTimeout;
    }

    @Override
    public String jobType() {
        return "HTTP_CALL";
    }

    @Override
    public String sampleExpression() {
        return "{\"url\":\"https://example.invalid/api/ping\",\"method\":\"GET\",\"headers\":{\"Authorization\":\"Bearer <token>\"}}";
    }

    @Override
    public JobResult execute(JobDefinition definition) {
        Future<JobResult> future = jobActionTaskExecutor.submit(() -> callHttp(definition));
        try {
            return future.get(executionTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw new IllegalStateException("HTTP_CALL job action thất bại: " + definition.id(), e.getCause());
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new IllegalStateException(
                    "HTTP_CALL job action quá thời gian chờ (" + executionTimeout + "): " + definition.id(), e);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("HTTP_CALL job action bị gián đoạn: " + definition.id(), e);
        }
    }

    private JobResult callHttp(JobDefinition definition) throws Exception {
        HttpCallExpression expression = objectMapper.readValue(definition.expression(), HttpCallExpression.class);
        HttpHeaders headers = new HttpHeaders();
        if (expression.headers() != null) {
            expression.headers().forEach(headers::set);
        }
        URI uri = toUri(expression.url());
        ResponseEntity<byte[]> response;
        try {
            response = restClient
                    .method(HttpMethod.valueOf(expression.method()))
                    .uri(uri)
                    .headers(h -> h.addAll(headers))
                    .retrieve()
                    .toEntity(byte[].class);
        } catch (RestClientResponseException e) {
            // message của e chứa body phản hồi -> không bao giờ giữ e làm cause
            throw new HttpCallFailedException("HTTP " + e.getStatusCode().value() + " từ " + uri.getHost());
        } catch (RestClientException e) {
            // ResourceAccessException & co. mang URL đầy đủ (path + query) -> chỉ giữ host và loại lỗi
            throw new HttpCallFailedException(
                    "Lỗi gọi HTTP tới " + uri.getHost() + ": " + e.getClass().getSimpleName());
        }
        byte[] body = response.getBody();
        int bytes = body == null ? 0 : body.length;
        int status = response.getStatusCode().value();
        log.info("HTTP_CALL job {} status={} bytes={}", definition.id(), status, bytes);
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("httpStatus", status);
        summary.put("method", expression.method());
        summary.put("host", uri.getHost());
        summary.put("responseBytes", bytes);
        return JobResult.succeeded(summary);
    }

    /** URL hợp lệ dùng nguyên văn; URL có ký tự cần encode (ví dụ dấu cách) thì encode như trước. */
    private static URI toUri(String url) {
        try {
            return URI.create(url);
        } catch (IllegalArgumentException e) {
            return UriComponentsBuilder.fromUriString(url).encode().build().toUri();
        }
    }

    record HttpCallExpression(String url, String method, Map<String, String> headers) {}
}
