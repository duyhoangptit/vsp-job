package com.system.reportjob.infrastructure.time;

/** SYSTEM = real time; FIXED = frozen at an instant; OFFSET = real time shifted by a duration. */
public enum ClockMode {
    SYSTEM,
    FIXED,
    OFFSET
}
