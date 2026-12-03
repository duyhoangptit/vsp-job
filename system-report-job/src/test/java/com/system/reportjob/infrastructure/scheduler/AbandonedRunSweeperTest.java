package com.system.reportjob.infrastructure.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.quartz.Scheduler;

import com.system.reportjob.usecase.ports.out.TaskExecutionHistoryRepositoryPort;

class AbandonedRunSweeperTest {

    private static final Instant NOW = Instant.parse("2026-12-03T10:00:00Z");

    private final TaskExecutionHistoryRepositoryPort historyRepositoryPort =
            mock(TaskExecutionHistoryRepositoryPort.class);
    private final Scheduler scheduler = mock(Scheduler.class);
    private final AbandonedRunSweeper sweeper = new AbandonedRunSweeper(
            historyRepositoryPort, scheduler, Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofHours(6));

    @Test
    void abandonsRunningRowsOfThisInstanceOnStartup() throws Exception {
        when(scheduler.getSchedulerInstanceId()).thenReturn("node-1");

        sweeper.start();

        verify(historyRepositoryPort).abandonRunning("node-1", NOW);
    }

    @Test
    void startupSweepFailureIsLoggedAndDoesNotBlockStartup() throws Exception {
        when(scheduler.getSchedulerInstanceId()).thenReturn("node-1");
        when(historyRepositoryPort.abandonRunning("node-1", NOW)).thenThrow(new IllegalStateException("db down"));

        assertThatCode(sweeper::start).doesNotThrowAnyException();
        assertThat(sweeper.isRunning()).isTrue();
    }

    @Test
    void abandonsRowsRunningLongerThanCutoff() {
        sweeper.sweep();

        verify(historyRepositoryPort).abandonRunningStartedBefore(NOW.minus(Duration.ofHours(6)), NOW);
    }
}
