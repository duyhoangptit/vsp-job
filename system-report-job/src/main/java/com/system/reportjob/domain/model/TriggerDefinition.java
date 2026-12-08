package com.system.reportjob.domain.model;

import java.time.LocalDateTime;
import java.time.LocalTime;

public sealed interface TriggerDefinition {

    /** Loại trigger tương ứng — dùng để lưu/khôi phục qua boundary (DTO, entity) mà không cần instanceof. */
    TriggerType type();

    record Cron(String cronExpression) implements TriggerDefinition {
        public Cron {
            if (cronExpression == null || cronExpression.isBlank()) {
                throw new IllegalArgumentException("cronExpression là bắt buộc với trigger kiểu CRON");
            }
        }

        @Override
        public TriggerType type() {
            return TriggerType.CRON;
        }
    }

    record Simple(int intervalInSeconds, int repeatCount, LocalDateTime startAt) implements TriggerDefinition {
        public Simple(int intervalInSeconds, int repeatCount) {
            this(intervalInSeconds, repeatCount, null);
        }

        public Simple {
            if (intervalInSeconds <= 0) {
                throw new IllegalArgumentException("intervalInSeconds phải lớn hơn 0 với trigger kiểu SIMPLE");
            }
        }

        @Override
        public TriggerType type() {
            return TriggerType.SIMPLE;
        }
    }

    record CalendarInterval(int intervalInDays, LocalDateTime startAt) implements TriggerDefinition {
        public CalendarInterval(int intervalInDays) {
            this(intervalInDays, null);
        }

        public CalendarInterval {
            if (intervalInDays <= 0) {
                throw new IllegalArgumentException("intervalInDays phải lớn hơn 0 với trigger kiểu CALENDAR_INTERVAL");
            }
        }

        @Override
        public TriggerType type() {
            return TriggerType.CALENDAR_INTERVAL;
        }
    }

    record DailyTimeInterval(LocalTime startingDailyAt, LocalTime endingDailyAt, int intervalInMinutes)
            implements TriggerDefinition {
        public DailyTimeInterval {
            if (startingDailyAt == null) {
                throw new IllegalArgumentException("startingDailyAt là bắt buộc với trigger kiểu DAILY_TIME_INTERVAL");
            }
            if (endingDailyAt == null) {
                throw new IllegalArgumentException("endingDailyAt là bắt buộc với trigger kiểu DAILY_TIME_INTERVAL");
            }
            if (!endingDailyAt.isAfter(startingDailyAt)) {
                throw new IllegalArgumentException(
                        "endingDailyAt phải sau startingDailyAt với trigger kiểu DAILY_TIME_INTERVAL");
            }
            if (intervalInMinutes <= 0) {
                throw new IllegalArgumentException(
                        "intervalInMinutes phải lớn hơn 0 với trigger kiểu DAILY_TIME_INTERVAL");
            }
        }

        @Override
        public TriggerType type() {
            return TriggerType.DAILY_TIME_INTERVAL;
        }
    }
}
