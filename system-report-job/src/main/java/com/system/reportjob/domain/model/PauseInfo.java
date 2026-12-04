package com.system.reportjob.domain.model;

import java.time.Instant;
import java.util.UUID;

public record PauseInfo(UUID pausedBy, Instant pausedAt) {}
