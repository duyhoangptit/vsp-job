package com.system.reportjob.usecase.service;

import java.time.ZoneId;

import com.system.reportjob.domain.model.TaskTimezone;
import com.system.reportjob.domain.model.TriggerDefinition;

/** Quy tắc lịch dùng chung cho preview và (sau này) ghi task. */
final class ScheduleRules {

    private ScheduleRules() {}

    /**
     * Quartz 2.5.2 không có múi giờ cho DailyTimeIntervalTrigger nên nó chạy theo múi giờ JVM; từ chối
     * {@code timezoneId} khác múi giờ server thay vì lặng lẽ lệch giờ.
     */
    static void requireSupportedTimezone(TriggerDefinition trigger, String timezoneId) {
        ZoneId requested = TaskTimezone.resolve(timezoneId);
        if (trigger instanceof TriggerDefinition.DailyTimeInterval && timezoneId != null && !timezoneId.isBlank()) {
            ZoneId system = ZoneId.systemDefault();
            if (!requested.normalized().equals(system.normalized())
                    && !requested.getRules().equals(system.getRules())) {
                throw new IllegalArgumentException("DAILY_TIME_INTERVAL chạy theo múi giờ server (" + system.getId()
                        + "); dùng CRON nếu cần múi giờ khác");
            }
        }
    }

    /** Múi giờ thực sự áp dụng: DAILY_TIME_INTERVAL theo server, còn lại theo task (rỗng = UTC). */
    static ZoneId effectiveZone(TriggerDefinition trigger, String timezoneId) {
        return trigger instanceof TriggerDefinition.DailyTimeInterval
                ? ZoneId.systemDefault()
                : TaskTimezone.resolve(timezoneId);
    }
}
