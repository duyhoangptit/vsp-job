package com.system.reportjob.domain.model;

import java.time.Instant;
import java.util.UUID;

/** Dòng task trên màn vận hành: cấu hình + trạng thái Quartz + giờ chạy + người tạm dừng + lần chạy cuối. */
public record TaskOverview(
        ScheduledTask task,
        JobDefinition definition,
        TriggerState state,
        FireTimes fireTimes,
        UUID pausedBy,
        Instant pausedAt,
        TaskExecutionRecord lastRun) {}
