package com.system.reportjob.usecase.ports.out;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;

import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.PageResult;
import com.system.reportjob.domain.model.PauseInfo;
import com.system.reportjob.domain.model.ScheduledTask;

public interface TaskRepositoryPort {
    ScheduledTask save(ScheduledTask task);

    /** Lưu job definition rồi task trong một giao dịch: task lỗi thì definition cũng rollback. */
    ScheduledTask saveWithNewDefinition(ScheduledTask task, JobDefinition definition);

    Optional<ScheduledTask> findById(UUID id);

    List<ScheduledTask> findAll();

    PageResult<ScheduledTask> search(String keyword, Pageable pageable);

    boolean existsByJobDefinitionId(UUID jobDefinitionId);

    void delete(UUID id);

    void markPaused(UUID taskId, UUID actorId, Instant at);

    void clearPaused(UUID taskId);

    /** Thông tin tạm dừng theo task; task không tạm dừng vắng mặt trong map. */
    Map<UUID, PauseInfo> pauseInfo(Collection<UUID> taskIds);
}
