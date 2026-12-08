package com.system.reportjob.infrastructure.persistence.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import com.system.reportjob.infrastructure.persistence.entity.TaskEntity;

public interface TaskJpaRepository extends JpaRepository<TaskEntity, UUID> {
    Page<TaskEntity> findByNameContainingIgnoreCase(String name, Pageable pageable);

    boolean existsByJobDefinitionId(UUID jobDefinitionId);

    /** Số task chưa xoá mềm theo definition, một truy vấn cho cả lô: mỗi phần tử là [jobDefinitionId, count]. */
    @Query(
            "select t.jobDefinitionId, count(t) from TaskEntity t where t.jobDefinitionId in :ids group by t.jobDefinitionId")
    List<Object[]> countByJobDefinitionIds(@Param("ids") Collection<UUID> ids);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update TaskEntity t set t.pausedBy = :actorId, t.pausedAt = :at where t.id = :id")
    int markPaused(@Param("id") UUID id, @Param("actorId") UUID actorId, @Param("at") Instant at);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update TaskEntity t set t.pausedBy = null, t.pausedAt = null where t.id = :id")
    int clearPaused(@Param("id") UUID id);
}
