package com.system.reportjob.domain.model;

import java.time.Instant;
import java.util.UUID;

public record HistoryQuery(
        UUID taskId, String taskName, ExecutionStatus status, TriggerSource triggerSource, Instant from, Instant to) {}
