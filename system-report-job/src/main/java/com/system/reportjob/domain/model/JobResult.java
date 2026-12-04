package com.system.reportjob.domain.model;

import java.util.Map;

/** Kết quả một lần chạy job action: tóm tắt không chứa dữ liệu nhạy cảm (không body HTTP). */
public record JobResult(Outcome outcome, String message, Map<String, Object> summary) {

    public enum Outcome {
        SUCCEEDED,
        SKIPPED
    }

    public JobResult {
        summary = summary == null ? Map.of() : summary;
    }

    public static JobResult succeeded(Map<String, Object> summary) {
        return new JobResult(Outcome.SUCCEEDED, null, summary);
    }

    public static JobResult skipped(String message) {
        return new JobResult(Outcome.SKIPPED, message, Map.of());
    }
}
