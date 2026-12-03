package com.system.reportjob.infrastructure.scheduler;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.system.reportjob.usecase.ports.out.TaskExecutionHistoryRepositoryPort;

import lombok.extern.slf4j.Slf4j;

/**
 * Đánh dấu {@code ABANDONED} các dòng lịch sử kẹt ở {@code RUNNING}:
 *
 * <ul>
 *   <li>Lúc khởi động: mọi dòng {@code RUNNING} của chính instance Quartz này — process trước đã
 *       chết giữa chừng nên chúng không bao giờ được hoàn tất. Chạy như một {@link SmartLifecycle}
 *       có phase nhỏ hơn {@code SchedulerFactoryBean} để xong <em>trước</em> khi Quartz bắn trigger
 *       đầu tiên; nếu chạy sau (ví dụ ở {@code ApplicationReadyEvent}) thì một lần chạy vừa được bắn
 *       lúc khởi động (misfire/recovery) sẽ bị đánh dấu bỏ dở nhầm, và {@code finish} sau đó không ghi
 *       đè được.
 *   <li>Định kỳ ({@code app.history.sweep-interval}): dòng {@code RUNNING} bắt đầu trước
 *       {@code now - app.history.abandon-after}, bất kể instance (instance đó có thể đã biến mất khỏi
 *       cluster). Câu UPDATE chỉ đụng dòng còn {@code RUNNING} nên chạy đồng thời trên nhiều node vẫn
 *       an toàn.
 * </ul>
 */
@Slf4j
@Component
@EnableScheduling
public class AbandonedRunSweeper implements SmartLifecycle {

    private final TaskExecutionHistoryRepositoryPort historyRepositoryPort;
    private final Scheduler scheduler;
    private final Clock clock;
    private final Duration abandonAfter;
    private volatile boolean running;

    public AbandonedRunSweeper(
            TaskExecutionHistoryRepositoryPort historyRepositoryPort,
            Scheduler scheduler,
            Clock clock,
            @Value("${app.history.abandon-after:6h}") Duration abandonAfter) {
        this.historyRepositoryPort = historyRepositoryPort;
        this.scheduler = scheduler;
        this.clock = clock;
        this.abandonAfter = abandonAfter;
    }

    /** Quét dòng RUNNING của instance này; lỗi chỉ log để không chặn khởi động. */
    @Override
    public void start() {
        running = true;
        try {
            String instanceId = scheduler.getSchedulerInstanceId();
            int abandoned = historyRepositoryPort.abandonRunning(instanceId, clock.instant());
            if (abandoned > 0) {
                log.warn("Đánh dấu ABANDONED {} lần chạy dở của instance {}", abandoned, instanceId);
            }
        } catch (SchedulerException | RuntimeException e) {
            log.error("Không quét được lần chạy dở của instance này lúc khởi động", e);
        }
    }

    @Scheduled(fixedDelayString = "${app.history.sweep-interval:15m}")
    public void sweep() {
        try {
            Instant now = clock.instant();
            int abandoned = historyRepositoryPort.abandonRunningStartedBefore(now.minus(abandonAfter), now);
            if (abandoned > 0) {
                log.warn("Đánh dấu ABANDONED {} lần chạy quá {}", abandoned, abandonAfter);
            }
        } catch (RuntimeException e) {
            log.error("Không quét được lần chạy quá hạn", e);
        }
    }

    @Override
    public void stop() {
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** Ngay trước {@code SchedulerFactoryBean} (phase mặc định {@link SmartLifecycle#DEFAULT_PHASE}). */
    @Override
    public int getPhase() {
        return SmartLifecycle.DEFAULT_PHASE - 1;
    }
}
