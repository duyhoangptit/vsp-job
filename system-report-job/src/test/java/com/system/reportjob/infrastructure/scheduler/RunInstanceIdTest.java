package com.system.reportjob.infrastructure.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.quartz.Scheduler;

class RunInstanceIdTest {

    private final Scheduler scheduler = mock(Scheduler.class);

    @Test
    void nonClusteredUsesHostName() throws Exception {
        when(scheduler.getSchedulerInstanceId()).thenReturn("NON_CLUSTERED");

        assertThat(new RunInstanceId("pod-a").resolve(scheduler)).isEqualTo("pod-a");
    }

    @Test
    void clusteredKeepsQuartzInstanceId() throws Exception {
        when(scheduler.getSchedulerInstanceId()).thenReturn("pod-a1733300000000");

        assertThat(new RunInstanceId("pod-a").resolve(scheduler)).isEqualTo("pod-a1733300000000");
    }

    @Test
    void defaultConstructorResolvesANonBlankHostName() throws Exception {
        when(scheduler.getSchedulerInstanceId()).thenReturn("NON_CLUSTERED");

        assertThat(new RunInstanceId().resolve(scheduler)).isNotBlank().isNotEqualTo("NON_CLUSTERED");
    }
}
