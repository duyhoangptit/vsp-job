package com.system.reportjob.infrastructure.security;

import java.util.Set;

/** Quyền {@code job.*} nằm trong claim {@code perms} của JWT do vsp-identity-service cấp. */
public final class JobPermissions {

    public static final String TASK_VIEW = "job.task.view";
    public static final String TASK_OPERATE = "job.task.operate";
    public static final String TASK_MANAGE = "job.task.manage";
    public static final String DEFINITION_MANAGE = "job.definition.manage";
    public static final String PGP_KEY_VIEW = "job.pgp_key.view";
    public static final String PGP_KEY_MANAGE = "job.pgp_key.manage";

    public static final Set<String> ALL =
            Set.of(TASK_VIEW, TASK_OPERATE, TASK_MANAGE, DEFINITION_MANAGE, PGP_KEY_VIEW, PGP_KEY_MANAGE);

    private JobPermissions() {}
}
