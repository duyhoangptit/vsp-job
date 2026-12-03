package com.system.reportjob.infrastructure.scheduler;

import java.net.InetAddress;
import java.net.UnknownHostException;

import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Id của process ghi vào {@code task_execution_history.instance_id} và dùng để quét lần chạy dở lúc
 * khởi động. Chế độ cluster: instance id của Quartz (đã duy nhất mỗi node). Chế độ không cluster:
 * Quartz trả {@code NON_CLUSTERED} cho MỌI process, nên dùng hostname (biến {@code HOSTNAME}, dự phòng
 * {@link InetAddress#getLocalHost()}) — pod mới trong rolling update có hostname khác nên không đánh
 * dấu nhầm lần chạy còn sống của pod cũ; chỉ một lần khởi động lại đúng host đó mới quét.
 */
@Component
public class RunInstanceId {

    static final String NON_CLUSTERED = "NON_CLUSTERED";

    private final String hostName;

    @Autowired
    public RunInstanceId() {
        this(detectHostName());
    }

    public RunInstanceId(String hostName) {
        this.hostName = hostName;
    }

    public String resolve(Scheduler scheduler) throws SchedulerException {
        String quartzId = scheduler.getSchedulerInstanceId();
        return NON_CLUSTERED.equals(quartzId) ? hostName : quartzId;
    }

    private static String detectHostName() {
        String env = System.getenv("HOSTNAME");
        if (env != null && !env.isBlank()) {
            return env;
        }
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException e) {
            throw new IllegalStateException("Không xác định được hostname cho instance id lịch sử chạy", e);
        }
    }
}
