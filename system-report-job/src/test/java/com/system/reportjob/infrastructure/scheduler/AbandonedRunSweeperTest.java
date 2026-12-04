package com.system.reportjob.infrastructure.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;
import org.quartz.Job;
import org.quartz.JobBuilder;
import org.quartz.Scheduler;
import org.quartz.TriggerBuilder;
import org.quartz.impl.StdSchedulerFactory;
import org.springframework.beans.factory.ObjectProvider;

import com.system.reportjob.usecase.ports.out.TaskExecutionHistoryRepositoryPort;

class AbandonedRunSweeperTest {

    private static final Instant NOW = Instant.parse("2026-12-03T10:00:00Z");

    /** Ghi thứ tự sự kiện giữa câu UPDATE quét và job thật sự chạy trên scheduler thật. */
    static final List<String> EVENTS = new CopyOnWriteArrayList<>();

    public static class RecordingJob implements Job {
        @Override
        public void execute(org.quartz.JobExecutionContext context) {
            EVENTS.add("job");
        }
    }

    private final TaskExecutionHistoryRepositoryPort historyRepositoryPort =
            mock(TaskExecutionHistoryRepositoryPort.class);
    private final Scheduler scheduler = mock(Scheduler.class);

    @SuppressWarnings("unchecked")
    private AbandonedRunSweeper sweeperFor(Scheduler target) {
        ObjectProvider<Scheduler> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(target);
        return new AbandonedRunSweeper(
                historyRepositoryPort,
                provider,
                new RunInstanceId("pod-a"),
                Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofHours(6));
    }

    @Test
    void abandonsRunningRowsOfThisInstanceOnStartup() throws Exception {
        when(scheduler.getSchedulerInstanceId()).thenReturn("node-1");

        sweeperFor(scheduler).schedulerStarting();

        verify(historyRepositoryPort).abandonRunning("node-1", NOW);
    }

    @Test
    void nonClusteredStartupSweepUsesTheHostDerivedIdNotTheSharedQuartzId() throws Exception {
        when(scheduler.getSchedulerInstanceId()).thenReturn("NON_CLUSTERED");

        sweeperFor(scheduler).schedulerStarting();

        verify(historyRepositoryPort).abandonRunning("pod-a", NOW);
    }

    @Test
    void startupSweepRunsOncePerProcess() throws Exception {
        when(scheduler.getSchedulerInstanceId()).thenReturn("node-1");
        AbandonedRunSweeper sweeper = sweeperFor(scheduler);

        sweeper.schedulerStarting();
        sweeper.schedulerStarting(); // start lại sau standby()

        verify(historyRepositoryPort, times(1)).abandonRunning(anyString(), any());
    }

    @Test
    void startupSweepFailureIsLoggedAndDoesNotBlockStartup() throws Exception {
        when(scheduler.getSchedulerInstanceId()).thenReturn("node-1");
        when(historyRepositoryPort.abandonRunning("node-1", NOW)).thenThrow(new IllegalStateException("db down"));

        assertThatCode(sweeperFor(scheduler)::schedulerStarting).doesNotThrowAnyException();
    }

    @Test
    void startupSweepFinishesBeforeAnyTriggerFires() throws Exception {
        EVENTS.clear();
        Properties props = new Properties();
        props.setProperty(StdSchedulerFactory.PROP_SCHED_INSTANCE_NAME, "sweeper-order-test");
        props.setProperty(StdSchedulerFactory.PROP_SCHED_INSTANCE_ID, "node-order");
        props.setProperty("org.quartz.threadPool.threadCount", "1");
        props.setProperty("org.quartz.jobStore.class", "org.quartz.simpl.RAMJobStore");
        Scheduler real = new StdSchedulerFactory(props).getScheduler();
        when(historyRepositoryPort.abandonRunning("node-order", NOW)).thenAnswer(inv -> {
            Thread.sleep(200); // UPDATE chậm: nếu trigger được bắn song song thì "job" sẽ chen trước
            EVENTS.add("sweep");
            return 0;
        });
        try {
            real.getListenerManager().addSchedulerListener(sweeperFor(real));
            // Trigger đã tới hạn trước khi scheduler start — giống misfire/recovery lúc khởi động.
            real.scheduleJob(
                    JobBuilder.newJob(RecordingJob.class)
                            .withIdentity("due-job")
                            .build(),
                    TriggerBuilder.newTrigger().startNow().build());

            real.start();

            await().atMost(Duration.ofSeconds(5)).until(() -> EVENTS.contains("job"));
            assertThat(EVENTS).containsExactly("sweep", "job");
        } finally {
            real.shutdown(true);
        }
    }

    @Test
    void abandonsRowsRunningLongerThanCutoff() {
        sweeperFor(scheduler).sweep();

        verify(historyRepositoryPort).abandonRunningStartedBefore(NOW.minus(Duration.ofHours(6)), NOW);
    }
}
