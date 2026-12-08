package com.system.reportjob.presentation.dto.response;

import java.time.Instant;
import java.util.List;

import com.system.reportjob.usecase.ports.in.SchedulePreview;

public record SchedulePreviewResponse(List<Instant> fireTimes, String effectiveTimezoneId) {

    public static SchedulePreviewResponse from(SchedulePreview preview) {
        return new SchedulePreviewResponse(
                preview.fireTimes(), preview.effectiveZone().getId());
    }
}
