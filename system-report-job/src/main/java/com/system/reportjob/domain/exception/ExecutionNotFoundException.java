package com.system.reportjob.domain.exception;

import java.util.UUID;

public class ExecutionNotFoundException extends BusinessException {
    public ExecutionNotFoundException(UUID executionId) {
        super(ErrorCode.EXECUTION_NOT_FOUND, executionId);
    }
}
