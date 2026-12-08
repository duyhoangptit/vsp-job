package com.system.reportjob.infrastructure.scheduler;

/**
 * Lịch SIMPLE hữu hạn có startAt đã qua và đã hết lần chạy. Preview coi là "không còn lần chạy nào" (danh sách
 * rỗng, để kiểm tra trước khi ghi của use case từ chối); dựng trigger thật thì trả 400 như mọi đầu vào sai.
 */
public class ScheduleExhaustedException extends IllegalArgumentException {

    public ScheduleExhaustedException() {
        super("Lịch không còn lần chạy nào");
    }
}
