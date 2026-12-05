package io.github.rakshitsharma0402.dataorbit.workflow;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import io.github.rakshitsharma0402.dataorbit.classification.ClassificationRequest;
import io.github.rakshitsharma0402.dataorbit.classification.ClassificationResult;
import io.github.rakshitsharma0402.dataorbit.classification.DatasetClassifier;
import io.github.rakshitsharma0402.dataorbit.status.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.status.ClassificationProvenance;
import io.github.rakshitsharma0402.dataorbit.status.DatasetNotFoundException;
import io.github.rakshitsharma0402.dataorbit.status.JobClaim;
import io.github.rakshitsharma0402.dataorbit.status.JobCommands;
import io.github.rakshitsharma0402.dataorbit.status.JobState;
import io.github.rakshitsharma0402.dataorbit.status.ObjectLocation;
import io.github.rakshitsharma0402.dataorbit.status.RetentionTier;
import io.github.rakshitsharma0402.dataorbit.status.StagedUpload;
import io.github.rakshitsharma0402.dataorbit.status.UploadCommands;
import io.github.rakshitsharma0402.dataorbit.status.VerifiedCopy;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferResult;
import io.github.rakshitsharma0402.dataorbit.validation.FileValidator;
import io.github.rakshitsharma0402.dataorbit.validation.ValidationIssue;
import io.github.rakshitsharma0402.dataorbit.validation.ValidationOutcome;
import io.github.rakshitsharma0402.dataorbit.validation.ValidationRequest;
import io.github.rakshitsharma0402.dataorbit.validation.ValidationResult;

/**
 * The Execute sequence (handbook chapters 11, 13 and 27), in three deliberate regions: a short claim
 * transaction, the long external work with no transaction open (validation stream, classification,
 * verified copy), and one short final commit. Each step's state change commits before the step
 * starts, so Status always shows the step in progress.
 *
 * <p>Nothing here deletes anything. After any failure the staged file and any copy stay where they
 * are, for reconciliation and for the staging-cleanup task that only a committed outcome creates.
 */
public final class DefaultWorkflowService implements WorkflowService {

    static final String READ_FAILED = "The staged file could not be read for validation.";
    static final String CLASSIFICATION_FAILED = "The file could not be assigned a storage tier.";
    static final String STORE_FAILED = "The file could not be copied to its storage tier and verified.";
    static final String QUARANTINE_FAILED = "The invalid file could not be copied to quarantine and verified.";
    static final String COMMIT_FAILED = "The processing result could not be recorded. The files were kept for recovery.";

    private static final Logger LOG = System.getLogger(DefaultWorkflowService.class.getName());

    private final UploadCommands uploads;
    private final JobCommands jobs;
    private final FileValidator validator;
    private final DatasetClassifier classifier;
    private final StorageService storage;
    private final ApplicationRunId runId;
    private final UUID policyId;

    /**
     * @param policyId the recorded classification-policy revision whose thresholds the classifier
     *     uses; recorded on every job as provenance
     */
    public DefaultWorkflowService(UploadCommands uploads, JobCommands jobs, FileValidator validator,
            DatasetClassifier classifier, StorageService storage, ApplicationRunId runId, UUID policyId) {
        this.uploads = Objects.requireNonNull(uploads, "uploads");
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.validator = Objects.requireNonNull(validator, "validator");
        this.classifier = Objects.requireNonNull(classifier, "classifier");
        this.storage = Objects.requireNonNull(storage, "storage");
        this.runId = Objects.requireNonNull(runId, "runId");
        this.policyId = Objects.requireNonNull(policyId, "policyId");
    }

    @Override
    public ExecutionResult execute(UUID datasetId) {
        Objects.requireNonNull(datasetId, "datasetId");
        JobClaim claim = new JobClaim(datasetId, UUID.randomUUID(), runId);
        jobs.claim(claim);
        return run(claim);
    }

    @Override
    public ExecutionResult retry(UUID datasetId) {
        Objects.requireNonNull(datasetId, "datasetId");
        JobClaim claim = new JobClaim(datasetId, UUID.randomUUID(), runId);
        jobs.claimRetry(claim);
        return run(claim);
    }

    private ExecutionResult run(JobClaim claim) {
        UUID datasetId = claim.datasetId();
        // The claim proved the dataset STAGED, and staged facts never change once recorded.
        StagedUpload staged = uploads.find(datasetId)
                .orElseThrow(() -> new DatasetNotFoundException(datasetId))
                .staged();
        Run run = new Run(claim, staged);
        try {
            return run.process();
        } catch (RuntimeException unexpected) {
            run.failQuietly(COMMIT_FAILED, unexpected);
            throw unexpected;
        }
    }

    /** One job's progress: the claim, the staged facts and the state last committed. */
    private final class Run {

        private final JobClaim claim;
        private final StagedUpload staged;
        private JobState state = JobState.PENDING;

        Run(JobClaim claim, StagedUpload staged) {
            this.claim = claim;
            this.staged = staged;
        }

        ExecutionResult process() {
            move(JobState.VALIDATING);
            ValidationResult validation;
            try {
                validation = validator.validate(new ValidationRequest(claim.datasetId(), reference(staged.location())));
            } catch (IOException readFailure) {
                // A read failure is never INVALID content: the job fails and the file stays staged.
                return fail(READ_FAILED, readFailure);
            }
            return validation.outcome() == ValidationOutcome.VALID ? store() : quarantine(validation);
        }

        private ExecutionResult store() {
            move(JobState.CLASSIFYING);
            ClassificationResult classification;
            try {
                classification = classifier.classify(new ClassificationRequest(claim.datasetId(), staged.sizeBytes()));
                if (!classification.datasetId().equals(claim.datasetId())
                        || classification.sizeBytes() != staged.sizeBytes()) {
                    throw new IllegalStateException("the classifier answered for another dataset or size");
                }
            } catch (RuntimeException defect) {
                // No fallback tier: a classifier defect fails the job.
                return fail(CLASSIFICATION_FAILED, defect);
            }
            RetentionTier tier = RetentionTier.valueOf(classification.tier().name());
            jobs.recordClassification(claim, new ClassificationProvenance(policyId, staged.sizeBytes(), tier));
            state = JobState.STORING;
            VerifiedTransferResult copy;
            try {
                copy = storage.transfer(new VerifiedTransferRequest(
                        claim.datasetId(), reference(staged.location()), classification.tier(), staged.sha256()));
                if (copy.tier() != classification.tier() || !matchesStaged(copy.sizeBytes(), copy.sha256Checksum())) {
                    throw new IOException("the verified copy does not match the staged file");
                }
            } catch (IOException copyFailure) {
                return fail(STORE_FAILED, copyFailure);
            }
            jobs.commitStored(claim, new VerifiedCopy(
                    location(copy.destinationReference()), copy.sizeBytes(), copy.sha256Checksum()));
            return completed();
        }

        private ExecutionResult quarantine(ValidationResult validation) {
            move(JobState.QUARANTINING);
            QuarantineResult copy;
            try {
                copy = storage.quarantine(new QuarantineRequest(
                        claim.datasetId(), reference(staged.location()), staged.sha256()));
                if (!matchesStaged(copy.sizeBytes(), copy.sha256Checksum())) {
                    throw new IOException("the quarantine copy does not match the staged file");
                }
            } catch (IOException copyFailure) {
                return fail(QUARANTINE_FAILED, copyFailure);
            }
            List<String> codes = validation.issues().stream().map(ValidationIssue::code).map(Enum::name).distinct().toList();
            jobs.commitQuarantined(claim, new VerifiedCopy(
                    location(copy.reference()), copy.sizeBytes(), copy.sha256Checksum()), codes);
            return completed();
        }

        private void move(JobState next) {
            jobs.advance(claim, state, next);
            state = next;
        }

        private boolean matchesStaged(long sizeBytes, String sha256) {
            return sizeBytes == staged.sizeBytes() && sha256.equals(staged.sha256());
        }

        private ExecutionResult completed() {
            state = JobState.COMPLETED;
            return new ExecutionResult(claim.jobId(), claim.datasetId(), state);
        }

        private ExecutionResult fail(String diagnostic, Exception cause) {
            LOG.log(Level.WARNING, "Job " + claim.jobId() + " of dataset " + claim.datasetId() + " failed in "
                    + state + "; staging was kept", cause);
            jobs.fail(claim, state, diagnostic);
            state = JobState.FAILED;
            return new ExecutionResult(claim.jobId(), claim.datasetId(), state);
        }

        /**
         * After an unexpected failure, such as a failed final commit, records FAILED if the job is
         * still active and still ours. If that fails too, the job stays active for reconciliation.
         */
        void failQuietly(String diagnostic, RuntimeException cause) {
            LOG.log(Level.ERROR, "Job " + claim.jobId() + " of dataset " + claim.datasetId()
                    + " stopped unexpectedly in " + state + "; its files were kept", cause);
            if (state.isTerminal()) {
                return;
            }
            try {
                jobs.fail(claim, state, diagnostic);
            } catch (RuntimeException alsoFailed) {
                cause.addSuppressed(alsoFailed);
            }
        }
    }

    private static StorageReference reference(ObjectLocation location) {
        return new StorageReference(location.provider(), location.objectKey());
    }

    private static ObjectLocation location(StorageReference reference) {
        return new ObjectLocation(reference.provider(), reference.objectKey());
    }
}
