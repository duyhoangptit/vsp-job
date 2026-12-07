package com.system.reportjob.presentation.dto.request;

import java.time.LocalDateTime;
import java.time.LocalTime;

import com.system.reportjob.domain.model.TriggerType;

/** Phần lịch chung của các request tạo/sửa/xem trước task, để controller map sang trigger ở một chỗ. */
public interface TriggerFieldsRequest {
    TriggerType triggerType();

    String cronExpression();

    Integer intervalInSeconds();

    Integer repeatCount();

    Integer intervalInDays();

    Integer intervalInMinutes();

    LocalTime startingDailyAt();

    LocalTime endingDailyAt();

    LocalDateTime startAt();
}
