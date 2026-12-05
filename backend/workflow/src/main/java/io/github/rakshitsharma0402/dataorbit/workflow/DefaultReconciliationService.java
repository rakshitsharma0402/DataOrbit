package io.github.rakshitsharma0402.dataorbit.workflow;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import io.github.rakshitsharma0402.dataorbit.status.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.status.DatasetNotFoundException;
import io.github.rakshitsharma0402.dataorbit.status.DatasetUpload;
import io.github.rakshitsharma0402.dataorbit.status.JobClaim;
import io.github.rakshitsharma0402.dataorbit.status.JobCommands;
import io.github.rakshitsharma0402.dataorbit.status.JobConflictException;
import io.github.rakshitsharma0402.dataorbit.status.JobState;
import io.github.rakshitsharma0402.dataorbit.status.ObjectLocation;
import io.github.rakshitsharma0402.dataorbit.status.PageRequest;
import io.github.rakshitsharma0402.dataorbit.status.ProcessingJob;
import io.github.rakshitsharma0402.dataorbit.status.StagedUpload;
import io.github.rakshitsharma0402.dataorbit.status.StatusQueries;
import io.github.rakshitsharma0402.dataorbit.status.UploadClaim;
import io.github.rakshitsharma0402.dataorbit.status.UploadCommands;
import io.github.rakshitsharma0402.dataorbit.status.UploadConflictException;
import io.github.rakshitsharma0402.dataorbit.status.UploadState;
import io.github.rakshitsharma0402.dataorbit.status.VerifiedCopy;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectCondition;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectEvidence;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageInspection;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageInspectionRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;

/**
 * Evidence-based startup reconciliation (handbook chapters 18 and 29).
 *
 * <p>An interrupted upload is marked RECOVERY_REQUIRED with its attempt and bytes kept; it is never
 * reclaimed by age. An interrupted job is first taken over, fenced on its previous owner, so that
 * owner can never commit again. Then:
 *
 * <ul>
 *   <li>PENDING, VALIDATING or CLASSIFYING: no copy was started. The job is FAILED with staging
 *       kept, and a manual retry may follow.
 *   <li>STORING or QUARANTINING (a copy may have finished before the final commit, JOB-02): Storage
 *       inspects the dataset's objects. The staged object must still match the staged size and
 *       SHA-256, and every other object must be a finalized copy of exactly those bytes; a
 *       mismatched, unreadable or partial object fails the job for review, with every object kept
 *       and retry blocked. With nothing else present, no copy finished: the job is FAILED and may
 *       be retried. With exactly one finalized copy, and this job the dataset's only job, that copy
 *       can only be this job's own, so its outcome is committed as the final commit would have done
 *       (limited metadata recovery). Otherwise the copy cannot be attributed to this job: the job is
 *       FAILED with every object kept, and a retry repeats the verified copy, which accepts an
 *       identical existing destination.
 * </ul>
 *
 * <p>Destinations are found through inspection only, with no knowledge of how Storage names
 * objects. Staging is never deleted here. A recovered outcome creates the same staging-cleanup task
 * as a normal commit, and maintenance removes staging later only after verifying the retained copy.
 */
public final class DefaultReconciliationService implements ReconciliationService {

    static final String INTERRUPTED_BEFORE_COPY =
            "Processing was interrupted by a restart before any copy was made. The staged file was kept.";
    static final String INTERRUPTED_NO_COPY =
            "Processing was interrupted by a restart and no copy was found. The staged file was kept.";
    static final String INTERRUPTED_UNATTRIBUTED_COPY = "Processing was interrupted by a restart. A verified copy"
            + " was found but could not be attributed to this job; every file was kept and a retry is safe.";
    static final String NEEDS_REVIEW = "Recovery requires review: the files left by an interrupted run could not be"
            + " verified. Every file was kept and retry is blocked.";

    private static final Logger LOG = System.getLogger(DefaultReconciliationService.class.getName());

    private final UploadCommands uploads;
    private final JobCommands jobs;
    private final StatusQueries status;
    private final StorageService storage;
    private final ApplicationRunId runId;

    public DefaultReconciliationService(UploadCommands uploads, JobCommands jobs, StatusQueries status,
            StorageService storage, ApplicationRunId runId) {
        this.uploads = Objects.requireNonNull(uploads, "uploads");
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.status = Objects.requireNonNull(status, "status");
        this.storage = Objects.requireNonNull(storage, "storage");
        this.runId = Objects.requireNonNull(runId, "runId");
    }

    @Override
    public ReconciliationReport reconcile() {
        Tally tally = new Tally();
        for (UploadClaim upload : uploads.findInterrupted(runId)) {
            try {
                uploads.markRecoveryRequired(upload);
                tally.uploadsMarked++;
            } catch (UploadConflictException | DatasetNotFoundException changed) {
                tally.conflicts++;
            }
        }
        for (ProcessingJob job : jobs.findInterrupted(runId)) {
            try {
                reconcile(job, tally);
            } catch (JobConflictException | DatasetNotFoundException changed) {
                LOG.log(Level.WARNING, "Job " + job.jobId() + " changed during reconciliation; left as it is");
                tally.conflicts++;
            }
        }
        return new ReconciliationReport(
                tally.uploadsMarked, tally.jobsFailed, tally.jobsRecovered, tally.jobsBlocked, tally.conflicts);
    }

    private void reconcile(ProcessingJob job, Tally tally) {
        JobClaim claim = jobs.takeOver(job, runId);
        JobState state = job.state();
        if (state == JobState.PENDING || state == JobState.VALIDATING || state == JobState.CLASSIFYING) {
            jobs.fail(claim, state, INTERRUPTED_BEFORE_COPY);
            tally.jobsFailed++;
            return;
        }
        Optional<StagedUpload> staged = uploads.find(job.datasetId())
                .filter(upload -> upload.state() == UploadState.STAGED)
                .map(DatasetUpload::staged);
        if (staged.isEmpty() || (state == JobState.STORING && job.provenance() == null)) {
            block(claim, state, tally, "its staged facts or tier are not recorded", null);
            return;
        }
        StorageReference source = reference(staged.get().location());
        StorageInspection inspection;
        try {
            inspection = storage.inspect(new StorageInspectionRequest(job.datasetId(), List.of(source)));
        } catch (IOException | RuntimeException inspectionFailed) {
            block(claim, state, tally, "Storage inspection failed", inspectionFailed);
            return;
        }
        Evidence evidence = new Evidence(inspection, source, staged.get());
        List<ObjectEvidence> copies = evidence.copies();
        if (!evidence.sourceIntact()) {
            block(claim, state, tally, "the staged object is not intact", null);
        } else if (copies.stream().anyMatch(copy -> !evidence.matchesStaged(copy))) {
            block(claim, state, tally, "a partial, unreadable or mismatched object was found", null);
        } else if (copies.isEmpty()) {
            jobs.fail(claim, state, INTERRUPTED_NO_COPY);
            tally.jobsFailed++;
        } else if (copies.size() == 1 && onlyJobOf(job)) {
            VerifiedCopy copy = new VerifiedCopy(
                    location(copies.getFirst().reference()), staged.get().sizeBytes(), staged.get().sha256());
            if (state == JobState.STORING) {
                jobs.commitStored(claim, copy);
            } else {
                // The validation issues were not recorded before the interruption; none are invented.
                jobs.commitQuarantined(claim, copy, List.of());
            }
            LOG.log(Level.INFO, "Job " + job.jobId() + " recovered from a verified copy left by an earlier run");
            tally.jobsRecovered++;
        } else {
            jobs.fail(claim, state, INTERRUPTED_UNATTRIBUTED_COPY);
            tally.jobsFailed++;
        }
    }

    /** Whether the dataset has no job but this one, so no other job can have made a copy. */
    private boolean onlyJobOf(ProcessingJob job) {
        return status.jobs(job.datasetId(), new PageRequest(0, 2)).totalItems() == 1;
    }

    private void block(JobClaim claim, JobState state, Tally tally, String reason, Exception cause) {
        LOG.log(Level.WARNING, "Job " + claim.jobId() + " of dataset " + claim.datasetId()
                + " needs review after a restart: " + reason + "; every object was kept", cause);
        jobs.failForReview(claim, state, NEEDS_REVIEW);
        tally.jobsBlocked++;
    }

    /** The inspection read against the staged facts. */
    private record Evidence(StorageInspection inspection, StorageReference source, StagedUpload staged) {

        boolean sourceIntact() {
            return inspection.objects().stream()
                    .filter(e -> e.reference().equals(source))
                    .anyMatch(this::matchesStaged);
        }

        /**
         * Every object that is neither the staged source nor an upload attempt's: what a copy may
         * have produced. Attempt-owned staging objects belong to upload reconciliation.
         */
        List<ObjectEvidence> copies() {
            return inspection.objects().stream()
                    .filter(e -> !e.reference().equals(source))
                    .filter(e -> e.uploadAttemptId() == null)
                    .toList();
        }

        boolean matchesStaged(ObjectEvidence e) {
            return e.condition() == ObjectCondition.FINALIZED
                    && e.observedSizeBytes() == staged.sizeBytes()
                    && staged.sha256().equals(e.observedSha256());
        }
    }

    private static final class Tally {
        int uploadsMarked;
        int jobsFailed;
        int jobsRecovered;
        int jobsBlocked;
        int conflicts;
    }

    private static StorageReference reference(ObjectLocation location) {
        return new StorageReference(location.provider(), location.objectKey());
    }

    private static ObjectLocation location(StorageReference reference) {
        return new ObjectLocation(reference.provider(), reference.objectKey());
    }
}
