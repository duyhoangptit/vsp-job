package com.system.reportjob.infrastructure.jobactions.batch.httpbatch;

/**
 * Lỗi gọi HTTP đã được làm sạch: chỉ có mã trạng thái / loại lỗi và host, cố ý KHÔNG giữ cause.
 * Exception gốc của Spring mang body phản hồi ({@code RestClientResponseException}) hoặc URL đầy đủ
 * kèm query ({@code ResourceAccessException}) — nếu bị bọc làm cause, chúng sẽ lọt vào stack trace
 * lưu ở lịch sử chạy và vào log của Quartz.
 */
public final class HttpCallFailedException extends RuntimeException {

    public HttpCallFailedException(String message) {
        super(message);
    }
}
