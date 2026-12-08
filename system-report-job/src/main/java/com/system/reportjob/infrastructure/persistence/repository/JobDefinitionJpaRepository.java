package com.system.reportjob.infrastructure.persistence.repository;

import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.system.reportjob.infrastructure.persistence.entity.JobDefinitionEntity;

public interface JobDefinitionJpaRepository extends JpaRepository<JobDefinitionEntity, UUID> {

    /** {@code pattern} đã ở dạng LIKE chữ thường (vd "%abc%"); {@code jobType} null = không lọc. */
    @Query(
            """
			select d from JobDefinitionEntity d
			where (cast(:jobType as string) is null or d.jobType = :jobType)
			and (lower(d.jobType) like :pattern or lower(coalesce(d.description, '')) like :pattern)
			""")
    Page<JobDefinitionEntity> search(
            @Param("pattern") String pattern, @Param("jobType") String jobType, Pageable pageable);
}
