package io.github.rakshitsharma0402.dataorbit.execution.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.DataOrbitException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCode;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;

/** An expected failure of a job command or query, with a {@link JobErrors} code and safe detail. */
public final class JobException extends DataOrbitException {

    public JobException(ErrorCode code, String safeDetail, JobId jobId) {
        super(code, safeDetail, jobId == null ? null : ResourceRef.of("JOB", jobId));
    }
}
