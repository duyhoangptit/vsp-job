package com.system.reportjob.domain.model;

import java.time.Instant;

/** Lần bắn trước/sau của trigger; cả hai null khi task chưa được lên lịch. */
public record FireTimes(Instant previous, Instant next) {

    public static FireTimes none() {
        return new FireTimes(null, null);
    }
}
