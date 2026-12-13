package io.github.rakshitsharma0402.dataorbit.execution.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCategory;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCode;

/** Error codes of the execution domain (specification 05, section 4). */
public final class JobErrors {

    public static final ErrorCode JOB_NOT_FOUND = new ErrorCode("JOB_NOT_FOUND", ErrorCategory.NOT_FOUND, "Job not found");
    /** The subject already has an active job, or the job changed while the request ran. */
    public static final ErrorCode JOB_CONFLICT = new ErrorCode("JOB_CONFLICT", ErrorCategory.CONFLICT, "Job conflict");
    public static final ErrorCode JOB_ALREADY_FINISHED =
            new ErrorCode("JOB_ALREADY_FINISHED", ErrorCategory.CONFLICT, "Job already finished");
    /** A review action on a job that is not {@code RECOVERY_REQUIRED}, or whose evidence is still uncertain. */
    public static final ErrorCode JOB_NOT_REVIEWABLE =
            new ErrorCode("JOB_NOT_REVIEWABLE", ErrorCategory.CONFLICT, "Job not reviewable");

    public static final ErrorCode TASK_NOT_FOUND =
            new ErrorCode("TASK_NOT_FOUND", ErrorCategory.NOT_FOUND, "Maintenance task not found");
    /** A review action on a task that is not {@code BLOCKED}, or whose evidence is still uncertain. */
    public static final ErrorCode TASK_NOT_REVIEWABLE =
            new ErrorCode("TASK_NOT_REVIEWABLE", ErrorCategory.CONFLICT, "Maintenance task not reviewable");

    private JobErrors() {
    }
}
