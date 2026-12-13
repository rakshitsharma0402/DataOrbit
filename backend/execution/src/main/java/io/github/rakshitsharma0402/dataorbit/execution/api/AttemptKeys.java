package io.github.rakshitsharma0402.dataorbit.execution.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/** Derives the key of one attempt of a job (see {@link JobRun#attemptKey()}). */
public final class AttemptKeys {

    private AttemptKeys() {
    }

    /** A name-based UUID of the job and attempt number: the same inputs always give the same key. */
    public static UUID of(JobId jobId, int attempt) {
        Objects.requireNonNull(jobId, "jobId");
        if (attempt < 1) {
            throw new IllegalArgumentException("attempt must be 1 or more");
        }
        return UUID.nameUUIDFromBytes(("dataorbit-job-attempt:" + jobId + ":" + attempt).getBytes(StandardCharsets.UTF_8));
    }
}
