package io.github.rakshitsharma0402.dataorbit.execution.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Reads jobs, their attempts and their history. Permission {@code job.read}. */
public interface JobQueries {

    /** @throws JobException {@link JobErrors#JOB_NOT_FOUND} if the workspace has no such job */
    JobView find(WorkspaceContext context, JobId jobId);

    /** The workspace's jobs, newest first, optionally only one state. */
    Page<JobView> list(WorkspaceContext context, JobState state, PageRequest page);

    /**
     * The jobs of a kind for one subject, newest first, optionally only one state and only those
     * created in {@code [createdFrom, createdTo)} (either bound may be null).
     */
    Page<JobView> listFor(WorkspaceContext context, JobKind kind, UUID subjectId, JobState state, Instant createdFrom,
            Instant createdTo, PageRequest page);

    /** The newest job of a kind for a subject, if any. */
    Optional<JobView> latestFor(WorkspaceContext context, JobKind kind, UUID subjectId);

    /** The job's attempts, oldest first. */
    List<JobAttemptView> attempts(WorkspaceContext context, JobId jobId);

    /** The job's history after {@code afterSequence} (0 for all), oldest first, at most {@code limit} entries. */
    List<JobEventView> events(WorkspaceContext context, JobId jobId, long afterSequence, int limit);
}
