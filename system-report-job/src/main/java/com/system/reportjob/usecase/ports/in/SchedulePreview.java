package com.system.reportjob.usecase.ports.in;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

/** Các mốc chạy dự kiến và múi giờ thực sự được áp dụng (DAILY_TIME_INTERVAL luôn là múi giờ server). */
public record SchedulePreview(List<Instant> fireTimes, ZoneId effectiveZone) {}
