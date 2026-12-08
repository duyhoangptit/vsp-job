package com.system.reportjob.infrastructure.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.verify;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.quartz.CronTrigger;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.Trigger;
import org.quartz.impl.matchers.KeyMatcher;
import org.quartz.listeners.JobListenerSupport;
import org.quartz.listeners.SchedulerListenerSupport;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.system.reportjob.domain.model.FireTimes;
import com.system.reportjob.domain.model.ScheduledTask;
import com.system.reportjob.domain.model.TriggerDefinition;
import com.system.reportjob.domain.model.TriggerState;
import com.system.reportjob.usecase.ports.in.ExecuteScheduledJobUseCase;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class QuartzSchedulerGatewayAdapterTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    QuartzSchedulerGatewayAdapter adapter;

    @Autowired
    Scheduler scheduler;

    @Autowired
    DataSource dataSource;

    @MockitoBean
    ExecuteScheduledJobUseCase executeScheduledJobUseCase;

    private ScheduledTask sample() {
        return new ScheduledTask(
                UUID.randomUUID(),
                "fast-task",
                "test",
                UUID.randomUUID(),
                new TriggerDefinition.Simple(1, 0),
                "UTC",
                1,
                null);
    }

    // A repeatCount=0 Simple trigger (as sample() builds) fires once ~immediately and then moves
    // straight to COMPLETE — pausing it races the scheduler noticing and firing it before the pause
    // takes effect. Repeats keep it in NORMAL between fires, so pause() reliably lands on a trigger
    // that is still live.
    private ScheduledTask sampleRepeating() {
        return new ScheduledTask(
                UUID.randomUUID(),
                "repeating-task",
                "test",
                UUID.randomUUID(),
                new TriggerDefinition.Simple(30, 10),
                "UTC",
                1,
                null);
    }

    @Test
    void scheduledTaskFiresAndInvokesUseCase() {
        ScheduledTask task = sample();

        adapter.scheduleTask(task);

        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> verify(executeScheduledJobUseCase).execute(task.id()));
    }

    @Test
    void pauseThenResumeChangesTriggerState() {
        ScheduledTask task = sampleRepeating();
        adapter.scheduleTask(task);

        adapter.pauseTask(task.id());
        await().atMost(Duration.ofSeconds(5)).until(() -> adapter.getTriggerState(task.id()) == TriggerState.PAUSED);

        adapter.resumeTask(task.id());
        await().atMost(Duration.ofSeconds(5)).until(() -> adapter.getTriggerState(task.id()) != TriggerState.PAUSED);
    }

    @Test
    void unscheduleRemovesTheJob() {
        ScheduledTask task = sample();
        adapter.scheduleTask(task);

        adapter.unscheduleTask(task.id());

        assertThat(adapter.getTriggerState(task.id())).isEqualTo(TriggerState.NONE);
    }

    @Test
    void triggerNowPutsManualSourceAndActor() throws Exception {
        ScheduledTask task = sampleRepeating();
        UUID actorId = UUID.randomUUID();
        AtomicReference<JobDataMap> manualTriggerData = new AtomicReference<>();
        String listenerName = "capture-" + task.id();
        scheduler
                .getListenerManager()
                .addJobListener(
                        new JobListenerSupport() {
                            @Override
                            public String getName() {
                                return listenerName;
                            }

                            @Override
                            public void jobToBeExecuted(JobExecutionContext context) {
                                JobDataMap data = context.getTrigger().getJobDataMap();
                                if (data.containsKey(JobDataKeys.TRIGGER_SOURCE)) {
                                    manualTriggerData.set(data);
                                }
                            }
                        },
                        KeyMatcher.keyEquals(QuartzIdentifiers.jobKey(task.id())));
        try {
            adapter.scheduleTask(task);

            adapter.triggerNow(task.id(), actorId);

            await().atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(manualTriggerData.get()).isNotNull());
            assertThat(manualTriggerData.get().getString(JobDataKeys.TRIGGER_SOURCE))
                    .isEqualTo("MANUAL");
            assertThat(manualTriggerData.get().getString(JobDataKeys.TRIGGERED_BY))
                    .isEqualTo(actorId.toString());
        } finally {
            scheduler.getListenerManager().removeJobListener(listenerName);
        }
    }

    @Test
    void fireTimesOfCronTask() {
        ScheduledTask task = new ScheduledTask(
                UUID.randomUUID(),
                "cron-task",
                "test",
                UUID.randomUUID(),
                new TriggerDefinition.Cron("0 0 1 * * ?"),
                "UTC",
                1,
                null);
        adapter.scheduleTask(task);

        FireTimes times = adapter.getFireTimes(task.id());

        assertThat(times.next()).isNotNull();
        assertThat(times.previous()).isNull();
    }

    @Test
    void fireTimesOfUnscheduledTaskAreNull() {
        FireTimes times = adapter.getFireTimes(UUID.randomUUID());

        assertThat(times.previous()).isNull();
        assertThat(times.next()).isNull();
    }

    // Hồi quy: LocalDataSourceJobStore là JobStoreCMT, khoá TRIGGER_ACCESS (SELECT ... FOR UPDATE trên
    // QRTZ_LOCKS) chỉ giữ được tới lúc commit khi thao tác chạy trong transaction Spring. Không có
    // transaction thì khoá nhả ngay và một lần bắn trigger song song ghi đè PAUSED -> lệnh tạm dừng bị mất.
    @Test
    void pauseHoldsTriggerAccessLockUntilCommit() throws Exception {
        ScheduledTask task = new ScheduledTask(
                UUID.randomUUID(),
                "lock-task",
                "test",
                UUID.randomUUID(),
                new TriggerDefinition.Cron("0 0 1 * * ?"),
                "UTC",
                1,
                null);
        adapter.scheduleTask(task);
        AtomicReference<Boolean> inTransaction = new AtomicReference<>();
        AtomicReference<String> lockProbe = new AtomicReference<>();
        String schedName = scheduler.getSchedulerName();
        SchedulerListenerSupport probe = new SchedulerListenerSupport() {
            @Override
            public void jobPaused(JobKey jobKey) {
                // Quartz gọi listener trên thread gọi pauseJob, sau khi JobStore ghi nhưng trước commit.
                inTransaction.set(TransactionSynchronizationManager.isActualTransactionActive());
                lockProbe.set(probeTriggerAccessLock(schedName));
            }
        };
        scheduler.getListenerManager().addSchedulerListener(probe);
        try {
            adapter.pauseTask(task.id());
        } finally {
            scheduler.getListenerManager().removeSchedulerListener(probe);
        }

        assertThat(inTransaction.get()).isTrue();
        assertThat(lockProbe.get()).isEqualTo("LOCKED");
        assertThat(adapter.getTriggerState(task.id())).isEqualTo(TriggerState.PAUSED);
    }

    @Test
    void triggerNowFiresPromptly() {
        ScheduledTask task = new ScheduledTask(
                UUID.randomUUID(),
                "manual-task",
                "test",
                UUID.randomUUID(),
                new TriggerDefinition.Cron("0 0 1 * * ?"),
                "UTC",
                1,
                null);
        adapter.scheduleTask(task);

        adapter.triggerNow(task.id(), UUID.randomUUID());

        // Thread scheduler phải chờ transaction commit (acquireTriggersWithinLock), không ngủ tới idleWaitTime 30s.
        await().atMost(Duration.ofSeconds(2))
                .untilAsserted(() -> verify(executeScheduledJobUseCase).execute(task.id()));
    }

    private static ScheduledTask cronTask(UUID id, String name, String cron) {
        return new ScheduledTask(
                id, name, "test", UUID.randomUUID(), new TriggerDefinition.Cron(cron), "bankHolidays", "UTC", 1, null);
    }

    private static String cronOf(Trigger trigger) {
        return ((CronTrigger) trigger).getCronExpression();
    }

    @Test
    void rescheduleKeepsPausedTaskPaused() throws Exception {
        UUID id = UUID.randomUUID();
        adapter.scheduleTask(cronTask(id, "old", "0 0 8 * * ?"));
        adapter.pauseTask(id);

        adapter.rescheduleTask(cronTask(id, "new", "0 30 9 * * ?"));

        assertThat(adapter.getTriggerState(id)).isEqualTo(TriggerState.PAUSED);
        assertThat(cronOf(scheduler.getTrigger(QuartzIdentifiers.triggerKey(id))))
                .isEqualTo("0 30 9 * * ?");
        assertThat(scheduler
                        .getJobDetail(QuartzIdentifiers.jobKey(id))
                        .getJobDataMap()
                        .getString("taskName"))
                .isEqualTo("new");
    }

    @Test
    void rescheduleReplacesTriggerOfRunningTask() throws Exception {
        UUID id = UUID.randomUUID();
        adapter.scheduleTask(cronTask(id, "old", "0 0 8 * * ?"));

        adapter.rescheduleTask(cronTask(id, "old", "0 30 9 * * ?"));

        assertThat(adapter.getTriggerState(id)).isEqualTo(TriggerState.NORMAL);
        assertThat(cronOf(scheduler.getTrigger(QuartzIdentifiers.triggerKey(id))))
                .isEqualTo("0 30 9 * * ?");
    }

    // Lệnh pause phải nằm trong cùng transaction với rescheduleJob (trước commit), để scheduler không thể
    // bắt trigger mới ở trạng thái WAITING giữa hai bước.
    @Test
    void reschedulePausesWithinTheSameTransaction() throws Exception {
        UUID id = UUID.randomUUID();
        adapter.scheduleTask(cronTask(id, "old", "0 0 8 * * ?"));
        adapter.pauseTask(id);
        AtomicReference<Boolean> inTransaction = new AtomicReference<>();
        AtomicReference<String> lockProbe = new AtomicReference<>();
        String schedName = scheduler.getSchedulerName();
        SchedulerListenerSupport probe = new SchedulerListenerSupport() {
            @Override
            public void triggerPaused(org.quartz.TriggerKey triggerKey) {
                inTransaction.set(TransactionSynchronizationManager.isActualTransactionActive());
                lockProbe.set(probeTriggerAccessLock(schedName));
            }
        };
        scheduler.getListenerManager().addSchedulerListener(probe);
        try {
            adapter.rescheduleTask(cronTask(id, "old", "0 30 9 * * ?"));
        } finally {
            scheduler.getListenerManager().removeSchedulerListener(probe);
        }

        assertThat(inTransaction.get()).isTrue();
        assertThat(lockProbe.get()).isEqualTo("LOCKED");
    }

    // Mỗi lần sửa lịch gửi lại startAt đã lưu: nếu startAt đã qua, Quartz coi là misfire và CALENDAR_INTERVAL
    // (SMART = FIRE_ONCE_NOW) chạy job ngay. Factory phải dời startAt tới mốc kế tiếp cùng giờ trong ngày.
    @Test
    void rescheduleCalendarIntervalWithPastStartAtDoesNotFireImmediately() throws Exception {
        UUID id = UUID.randomUUID();
        ZoneId zone = ZoneId.of("Asia/Ho_Chi_Minh");
        LocalDateTime nextRun = LocalDateTime.now(zone).plusHours(1).truncatedTo(ChronoUnit.MINUTES);
        LocalDateTime pastStartAt = nextRun.minusDays(4);
        adapter.scheduleTask(cronTask(id, "cal", "0 0 8 * * ?"));

        adapter.rescheduleTask(new ScheduledTask(
                id,
                "cal",
                "test",
                UUID.randomUUID(),
                new TriggerDefinition.CalendarInterval(2, pastStartAt),
                "Asia/Ho_Chi_Minh",
                1,
                null));

        Trigger trigger = scheduler.getTrigger(QuartzIdentifiers.triggerKey(id));
        Instant expected = nextRun.atZone(zone).toInstant();
        assertThat(trigger.getNextFireTime().toInstant()).isEqualTo(expected);
        assertThat(trigger.getNextFireTime().toInstant()).isAfterOrEqualTo(Instant.now());
        verify(executeScheduledJobUseCase, after(3000).never()).execute(id);
        assertThat(adapter.getFireTimes(id).next()).isEqualTo(expected);
    }

    @Test
    void rescheduleOfUnscheduledTaskStaysUnscheduled() {
        UUID id = UUID.randomUUID();
        assertThat(adapter.getTriggerState(id)).isEqualTo(TriggerState.NONE);

        adapter.rescheduleTask(cronTask(id, "x", "0 30 9 * * ?"));

        assertThat(adapter.getTriggerState(id)).isEqualTo(TriggerState.NONE);
    }

    @Test
    void renameKeepsTriggerAndFireTimes() throws Exception {
        UUID id = UUID.randomUUID();
        adapter.scheduleTask(cronTask(id, "old", "0 0 8 * * ?"));
        adapter.pauseTask(id);
        Trigger before = scheduler.getTrigger(QuartzIdentifiers.triggerKey(id));

        adapter.renameTask(id, "renamed");

        Trigger after = scheduler.getTrigger(QuartzIdentifiers.triggerKey(id));
        assertThat(after.getNextFireTime()).isEqualTo(before.getNextFireTime());
        assertThat(after.getStartTime()).isEqualTo(before.getStartTime());
        assertThat(after.getCalendarName()).isEqualTo("bankHolidays");
        assertThat(adapter.getTriggerState(id)).isEqualTo(TriggerState.PAUSED);
        JobDataMap data = scheduler.getJobDetail(QuartzIdentifiers.jobKey(id)).getJobDataMap();
        assertThat(data.getString("taskName")).isEqualTo("renamed");
        assertThat(data.getString("taskId")).isEqualTo(id.toString());
    }

    @Test
    void renameOfUnscheduledTaskDoesNothing() {
        UUID id = UUID.randomUUID();

        adapter.renameTask(id, "renamed");

        assertThat(adapter.getTriggerState(id)).isEqualTo(TriggerState.NONE);
    }

    private String probeTriggerAccessLock(String schedName) {
        try (Connection other = dataSource.getConnection()) {
            other.setAutoCommit(false);
            try (var ps = other.prepareStatement(
                    "select 1 from qrtz_locks where sched_name = ? and lock_name = 'TRIGGER_ACCESS' for update nowait")) {
                ps.setString(1, schedName);
                ps.executeQuery().close();
                return "FREE";
            } catch (SQLException e) {
                return "55P03".equals(e.getSQLState()) ? "LOCKED" : "ERROR " + e.getSQLState();
            } finally {
                other.rollback();
            }
        } catch (SQLException e) {
            return "ERROR " + e.getSQLState();
        }
    }
}
