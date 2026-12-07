package com.system.reportjob.domain.model;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** Quy ước múi giờ của task: rỗng nghĩa là UTC; id sai bị từ chối thay vì lặng lẽ rơi về GMT. */
public final class TaskTimezone {

    private TaskTimezone() {}

    public static ZoneId resolve(String timezoneId) {
        if (timezoneId == null || timezoneId.isBlank()) {
            return ZoneOffset.UTC;
        }
        try {
            return ZoneId.of(timezoneId);
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("timezoneId không hợp lệ: " + timezoneId);
        }
    }
}
