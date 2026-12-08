package com.system.reportjob.usecase.ports.in;

import com.system.reportjob.domain.model.ScheduledTask;

/** Kết quả tạo task; {@code scheduled=false} kèm {@code scheduleError} khi task đã lưu nhưng kích hoạt Quartz lỗi. */
public record CreateTaskResult(ScheduledTask task, boolean scheduled, String scheduleError) {}
