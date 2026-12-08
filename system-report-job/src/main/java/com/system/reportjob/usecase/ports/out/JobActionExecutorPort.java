package com.system.reportjob.usecase.ports.out;

import java.util.List;

import com.system.reportjob.domain.model.JobDefinition;
import com.system.reportjob.domain.model.JobResult;
import com.system.reportjob.domain.model.JobTypeInfo;

public interface JobActionExecutorPort {
    JobResult execute(JobDefinition definition);

    /**
     * Kiểm tra job type có action và expression (nếu khác null) là JSON hợp lệ.
     *
     * @throws com.system.reportjob.domain.exception.BusinessException JOB_TYPE_UNKNOWN
     * @throws IllegalArgumentException expression không phải JSON hợp lệ
     */
    void validate(String jobType, String expression);

    /** Các job type đăng ký, sắp theo jobType, kèm expression mẫu. */
    List<JobTypeInfo> jobTypes();
}
