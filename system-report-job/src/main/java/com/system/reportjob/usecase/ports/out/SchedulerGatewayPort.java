package com.system.reportjob.usecase.ports.out;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.system.reportjob.domain.model.FireTimes;
import com.system.reportjob.domain.model.ScheduledTask;
import com.system.reportjob.domain.model.TriggerDefinition;
import com.system.reportjob.domain.model.TriggerState;

public interface SchedulerGatewayPort {
    void scheduleTask(ScheduledTask task);

    /**
     * Thay trigger (và tên trong job data) của task đã lên lịch bằng cấu hình hiện tại của {@code task}. Task
     * đang tạm dừng vẫn tạm dừng; task chưa lên lịch thì không làm gì.
     */
    void rescheduleTask(ScheduledTask task);

    /** Cập nhật tên task trong job data, giữ nguyên trigger; task chưa lên lịch thì không làm gì. */
    void renameTask(UUID taskId, String name);

    void unscheduleTask(UUID taskId);

    void pauseTask(UUID taskId);

    void resumeTask(UUID taskId);

    /**
     * Yêu cầu Quartz thực thi job của task này ngay lập tức, một lần, mà không ảnh hưởng tới lịch
     * chạy định kỳ hiện có. Task phải đã được {@link #scheduleTask} trước đó (job phải tồn tại
     * trong Quartz). Lần chạy được ghi lịch sử với nguồn {@code MANUAL} và người bấm {@code actorId}.
     */
    void triggerNow(UUID taskId, UUID actorId);

    TriggerState getTriggerState(UUID taskId);

    /** Lần bắn trước/sau của task; cả hai null nếu task chưa lên lịch. */
    FireTimes getFireTimes(UUID taskId);

    /** Tính {@code count} mốc chạy kế tiếp của trigger kể từ bây giờ; không chạm vào scheduler. */
    List<Instant> previewFireTimes(TriggerDefinition trigger, String timezoneId, int count);
}
