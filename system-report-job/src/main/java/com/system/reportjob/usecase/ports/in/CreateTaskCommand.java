package com.system.reportjob.usecase.ports.in;

import java.util.UUID;

import com.system.reportjob.domain.model.TriggerDefinition;

/**
 * Đúng một trong {@code jobDefinitionId} / {@code newJobDefinition} phải có; {@code startNow} = kích hoạt
 * Quartz ngay sau khi lưu.
 */
public record CreateTaskCommand(
        String name,
        String group,
        UUID jobDefinitionId,
        TriggerDefinition trigger,
        String calendarName,
        String timezoneId,
        Integer priority,
        String description,
        CreateJobDefinitionCommand newJobDefinition,
        boolean startNow) {

    /** Tương thích ngược: không tạo definition mới, không kích hoạt ngay. */
    public CreateTaskCommand(
            String name,
            String group,
            UUID jobDefinitionId,
            TriggerDefinition trigger,
            String calendarName,
            String timezoneId,
            Integer priority,
            String description) {
        this(name, group, jobDefinitionId, trigger, calendarName, timezoneId, priority, description, null, false);
    }

    /** Tương thích ngược với code hiện có chưa truyền calendarName (mặc định null). */
    public CreateTaskCommand(
            String name,
            String group,
            UUID jobDefinitionId,
            TriggerDefinition trigger,
            String timezoneId,
            Integer priority,
            String description) {
        this(name, group, jobDefinitionId, trigger, null, timezoneId, priority, description, null, false);
    }
}
