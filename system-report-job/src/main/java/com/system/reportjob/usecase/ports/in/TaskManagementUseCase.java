package com.system.reportjob.usecase.ports.in;

import java.util.UUID;

import org.springframework.data.domain.Pageable;

import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.domain.model.ScheduledTask;
import com.system.reportjob.domain.model.TaskDetail;
import com.system.reportjob.domain.model.TaskOverview;
import com.system.reportjob.domain.model.TriggerDefinition;
import com.system.reportjob.domain.model.TriggerState;

public interface TaskManagementUseCase {
    /**
     * Tạo task (kèm job definition mới nếu có). Mọi kiểm tra chạy trước khi ghi; kích hoạt Quartz lỗi không
     * làm mất task — xem {@link CreateTaskResult}.
     */
    CreateTaskResult create(CreateTaskCommand command);

    /**
     * Sửa task, giữ nguyên job definition và calendar. Chỉ dựng lại trigger Quartz khi lịch (trigger hoặc
     * múi giờ) đổi; task đang tạm dừng vẫn tạm dừng, task chưa lên lịch vẫn chưa lên lịch.
     */
    TaskOverview update(UUID taskId, UpdateTaskCommand command);

    void start(UUID taskId);

    /** Tạm dừng task; ghi lại {@code actorId} là người tạm dừng. */
    void pause(UUID taskId, UUID actorId);

    /** Tiếp tục task; xoá thông tin người tạm dừng. */
    void resume(UUID taskId, UUID actorId);

    /**
     * Kích hoạt job của task này chạy ngay lập tức (một lần), không cần đợi lịch cron/interval —
     * hữu ích để test. Task phải đã được {@link #start} trước đó. {@code actorId} là người bấm, ghi vào
     * lịch sử lần chạy.
     */
    void triggerNow(UUID taskId, UUID actorId);

    void delete(UUID taskId);

    void startAll();

    PageResult<ScheduledTask> search(String keyword, Pageable pageable);

    TaskDetail getDetail(UUID taskId);

    /** Tìm task kèm trạng thái Quartz, giờ chạy, người tạm dừng và lần chạy cuối; {@code state} null = mọi trạng thái. */
    PageResult<TaskOverview> searchOverview(String keyword, TriggerState state, Pageable pageable);

    TaskOverview getOverview(UUID taskId);

    /** Xem trước {@code count} (1–20) mốc chạy kế tiếp của một cấu hình trigger, không lưu gì. */
    SchedulePreview previewSchedule(TriggerDefinition trigger, String timezoneId, int count);
}
