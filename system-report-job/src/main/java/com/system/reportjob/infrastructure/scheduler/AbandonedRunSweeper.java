package com.system.reportjob.infrastructure.scheduler;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;

import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.listeners.SchedulerListenerSupport;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.system.reportjob.usecase.ports.out.TaskExecutionHistoryRepositoryPort;

import lombok.extern.slf4j.Slf4j;

/**
 * Đánh dấu {@code ABANDONED} các dòng lịch sử kẹt ở {@code RUNNING}:
 *
 * <ul>
 *   <li>Lúc khởi động: mọi dòng {@code RUNNING} của chính instance này (id theo {@link RunInstanceId}:
 *       instance id Quartz khi cluster, hostname khi không cluster) — process trước đã
 *       chết giữa chừng nên chúng không bao giờ được hoàn tất. Chạy trong
 *       {@link #schedulerStarting()} — Quartz gọi callback này trong {@code QuartzScheduler.start()}
 *       <em>trước</em> khi mở thread bắn trigger ({@code togglePause(false)}), nên không lần chạy nào
 *       của process này kịp ghi dòng RUNNING trước câu UPDATE. Nếu quét muộn hơn (ví dụ ở
 *       {@code ApplicationReadyEvent}, hay SmartLifecycle — phase không có tác dụng vì bean phụ thuộc
 *       {@code Scheduler} được start sau chính scheduler) thì một lần chạy vừa được bắn lúc khởi động
 *       (misfire/recovery) sẽ bị đánh dấu bỏ dở nhầm, và {@code finish} sau đó không ghi đè được. Chỉ
 *       quét một lần mỗi process (bỏ qua lần start lại sau {@code standby()}). Đăng ký làm scheduler
 *       listener trong {@code QuartzClusterConfig}.
 *   <li>Định kỳ ({@code app.history.sweep-interval}): dòng {@code RUNNING} bắt đầu trước
 *       {@code now - app.history.abandon-after}, bất kể instance (instance đó có thể đã biến mất khỏi
 *       cluster). Câu UPDATE chỉ đụng dòng còn {@code RUNNING} nên chạy đồng thời trên nhiều node vẫn
 *       an toàn.
 * </ul>
 */
@Slf4j
@Component
@EnableScheduling
public class AbandonedRunSweeper extends SchedulerListenerSupport {

    private final TaskExecutionHistoryRepositoryPort historyRepositoryPort;
    // Lazy: bean này được truyền vào chính SchedulerFactoryBean (listener), nên không được phụ thuộc
    // Scheduler lúc khởi tạo; tới schedulerStarting() thì Scheduler chắc chắn đã có.
    private final ObjectProvider<Scheduler> scheduler;
    private final RunInstanceId runInstanceId;
    private final Clock clock;
    private final Duration abandonAfter;
    private final AtomicBoolean startupSwept = new AtomicBoolean();

    public AbandonedRunSweeper(
            TaskExecutionHistoryRepositoryPort historyRepositoryPort,
            ObjectProvider<Scheduler> scheduler,
            RunInstanceId runInstanceId,
            Clock clock,
            @Value("${app.history.abandon-after:6h}") Duration abandonAfter) {
        this.historyRepositoryPort = historyRepositoryPort;
        this.scheduler = scheduler;
        this.runInstanceId = runInstanceId;
        this.clock = clock;
        this.abandonAfter = abandonAfter;
    }

    /** Quét dòng RUNNING của instance này, một lần mỗi process; lỗi chỉ log để không chặn khởi động. */
    @Override
    public void schedulerStarting() {
        if (!startupSwept.compareAndSet(false, true)) {
            return;
        }
        try {
            String instanceId = runInstanceId.resolve(scheduler.getObject());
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
}
