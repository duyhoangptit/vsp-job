package com.system.reportjob.usecase.ports.in;

import com.system.reportjob.domain.model.TriggerDefinition;

/** Dữ liệu sửa task; không đổi được job definition và calendar (giữ giá trị đang lưu). */
public record UpdateTaskCommand(
        String name,
        String group,
        TriggerDefinition trigger,
        String timezoneId,
        Integer priority,
        String description) {}
