package io.github.rakshitsharma0402.dataorbit.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.github.rakshitsharma0402.dataorbit.classification.ClassificationPolicy;
import io.github.rakshitsharma0402.dataorbit.classification.ClassificationRequest;
import io.github.rakshitsharma0402.dataorbit.classification.ClassificationResult;
import io.github.rakshitsharma0402.dataorbit.classification.DatasetClassifier;
import io.github.rakshitsharma0402.dataorbit.classification.ThresholdDatasetClassifier;
import io.github.rakshitsharma0402.dataorbit.status.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.status.ClassificationProvenance;
import io.github.rakshitsharma0402.dataorbit.status.DatasetUpload;
import io.github.rakshitsharma0402.dataorbit.status.JobClaim;
import io.github.rakshitsharma0402.dataorbit.status.JobCommands;
import io.github.rakshitsharma0402.dataorbit.status.JobConflictException;
import io.github.rakshitsharma0402.dataorbit.status.JobState;
import io.github.rakshitsharma0402.dataorbit.status.NewDataset;
import io.github.rakshitsharma0402.dataorbit.status.ObjectLocation;
import io.github.rakshitsharma0402.dataorbit.status.ProcessingJob;
import io.github.rakshitsharma0402.dataorbit.status.RetentionTier;
import io.github.rakshitsharma0402.dataorbit.status.StagedUpload;
import io.github.rakshitsharma0402.dataorbit.status.UploadClaim;
import io.github.rakshitsharma0402.dataorbit.status.UploadCommands;
import io.github.rakshitsharma0402.dataorbit.status.UploadState;
import io.github.rakshitsharma0402.dataorbit.status.VerifiedCopy;
import io.github.rakshitsharma0402.dataorbit.storage.api.CleanupResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineRemovalRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingCleanupRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageInspection;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageInspectionRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageTier;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferResult;
import io.github.rakshitsharma0402.dataorbit.validation.FileValidator;
import io.github.rakshitsharma0402.dataorbit.validation.ValidationIssue;
import io.github.rakshitsharma0402.dataorbit.validation.ValidationIssueCode;
import io.github.rakshitsharma0402.dataorbit.validation.ValidationOutcome;
import io.github.rakshitsharma0402.dataorbit.validation.ValidationResult;

/**
 * The Execute sequence with in-memory ports: the order of steps, the valid and invalid branches,
 * and every operational failure from drill cards 5 to 9 (handbook chapter 29). No test may see a
 * deletion: the storage fake fails the test on any cleanup or removal call.
 */
class DefaultWorkflowServiceTest {

    private static final UUID DATASET = UUID.randomUUID();
    private static final UUID POLICY = UUID.randomUUID();
    private static final ApplicationRunId RUN = ApplicationRunId.random();
    private static final String SHA = "ab".repeat(32);
    private static final long SIZE = 1_200;
    private static final ObjectLocation STAGED = new ObjectLocation("local", "staging/" + DATASET + "/a.csv");
    private static final StorageReference HOT_COPY = new StorageReference("local", "hot/" + DATASET + "/" + DATASET + ".csv");
    private static final StorageReference QUARANTINE_COPY =
            new StorageReference("local", "quarantine/" + DATASET + "/" + DATASET + ".csv");

    private final FakeJobs jobs = new FakeJobs();
    private final FakeStorage storage = new FakeStorage();
    private FileValidator validator = request -> new ValidationResult(request.datasetId(), ValidationOutcome.VALID, List.of(), false);
    private DatasetClassifier classifier = new ThresholdDatasetClassifier(ClassificationPolicy.DEFAULTS);

    @Test
    void aValidFileIsClassifiedStoredAndCommitted() {
        ExecutionResult result = service().execute(DATASET);

        assertThat(result.state()).isEqualTo(JobState.COMPLETED);
        assertThat(result.datasetId()).isEqualTo(DATASET);
        assertThat(result.jobId()).isEqualTo(jobs.claim.jobId());
        assertThat(jobs.calls).containsExactly(
                "claim", "advance PENDING->VALIDATING", "advance VALIDATING->CLASSIFYING",
                "classified " + new ClassificationProvenance(POLICY, SIZE, RetentionTier.HOT),
                "commitStored " + new VerifiedCopy(new ObjectLocation("local", HOT_COPY.objectKey()), SIZE, SHA));
        assertThat(storage.calls).containsExactly("transfer HOT from " + STAGED.objectKey() + " sha " + SHA);
    }

    @Test
    void anInvalidFileIsQuarantinedAndTheJobCompletes() {
        validator = request -> new ValidationResult(request.datasetId(), ValidationOutcome.INVALID, List.of(
                ValidationIssue.of(ValidationIssueCode.MALFORMED_CSV, 3),
                ValidationIssue.of(ValidationIssueCode.MALFORMED_CSV, 9),
                ValidationIssue.of(ValidationIssueCode.EMPTY_HEADER, 1)), false);

        ExecutionResult result = service().execute(DATASET);

        assertThat(result.state()).isEqualTo(JobState.COMPLETED);
        assertThat(jobs.calls).containsExactly(
                "claim", "advance PENDING->VALIDATING", "advance VALIDATING->QUARANTINING",
                "commitQuarantined " + new VerifiedCopy(new ObjectLocation("local", QUARANTINE_COPY.objectKey()), SIZE, SHA)
                        + " [MALFORMED_CSV, EMPTY_HEADER]");
        assertThat(storage.calls).containsExactly("quarantine from " + STAGED.objectKey() + " sha " + SHA);
    }

    @Test
    void aConflictingClaimStartsNothing() {
        jobs.refuseClaim = true;

        assertThatThrownBy(() -> service().execute(DATASET)).isInstanceOf(JobConflictException.class);

        assertThat(jobs.calls).containsExactly("claim");
        assertThat(storage.calls).isEmpty();
    }

    @Test
    void aValidationReadFailureFailsTheJobAndIsNeverInvalid() {
        validator = request -> {
            throw new StorageException(StorageFailure.READ_FAILED, "injected read failure");
        };

        ExecutionResult result = service().execute(DATASET);

        assertThat(result.state()).isEqualTo(JobState.FAILED);
        assertThat(jobs.calls).containsExactly("claim", "advance PENDING->VALIDATING",
                "fail VALIDATING " + DefaultWorkflowService.READ_FAILED);
        assertThat(storage.calls).isEmpty();
    }

    @Test
    void aClassifierDefectFailsTheJobWithoutAFallbackTier() {
        classifier = request -> {
            throw new IllegalStateException("injected classifier defect");
        };

        ExecutionResult result = service().execute(DATASET);

        assertThat(result.state()).isEqualTo(JobState.FAILED);
        assertThat(jobs.calls).containsExactly("claim", "advance PENDING->VALIDATING",
                "advance VALIDATING->CLASSIFYING", "fail CLASSIFYING " + DefaultWorkflowService.CLASSIFICATION_FAILED);
        assertThat(storage.calls).isEmpty();
    }

    @Test
    void aClassifierAnsweringForAnotherDatasetFailsTheJob() {
        classifier = request -> new ClassificationResult(UUID.randomUUID(), request.sizeBytes(), StorageTier.HOT,
                ClassificationPolicy.DEFAULTS);

        assertThat(service().execute(DATASET).state()).isEqualTo(JobState.FAILED);
        assertThat(jobs.calls).last().asString().startsWith("fail CLASSIFYING");
        assertThat(storage.calls).isEmpty();
    }

    @Test
    void aFailedCopyFailsTheJobAndCommitsNothing() {
        storage.transferFailure = new IOException("injected write failure");

        ExecutionResult result = service().execute(DATASET);

        assertThat(result.state()).isEqualTo(JobState.FAILED);
        assertThat(jobs.calls).last().asString().isEqualTo("fail STORING " + DefaultWorkflowService.STORE_FAILED);
        assertThat(jobs.calls).noneMatch(call -> call.startsWith("commit"));
    }

    @Test
    void aMismatchedCopyFailsTheJobAndCommitsNothing() {
        storage.transferSha = "cd".repeat(32);

        ExecutionResult result = service().execute(DATASET);

        assertThat(result.state()).isEqualTo(JobState.FAILED);
        assertThat(jobs.calls).last().asString().isEqualTo("fail STORING " + DefaultWorkflowService.STORE_FAILED);
        assertThat(jobs.calls).noneMatch(call -> call.startsWith("commit"));
    }

    @Test
    void aFailedQuarantineCopyFailsTheJobAndNeverMarksItQuarantined() {
        validator = request -> new ValidationResult(request.datasetId(), ValidationOutcome.INVALID,
                List.of(ValidationIssue.of(ValidationIssueCode.EMPTY_FILE)), false);
        storage.quarantineFailure = new StorageException(StorageFailure.CHECKSUM_MISMATCH, "injected mismatch");

        ExecutionResult result = service().execute(DATASET);

        assertThat(result.state()).isEqualTo(JobState.FAILED);
        assertThat(jobs.calls).last().asString().isEqualTo("fail QUARANTINING " + DefaultWorkflowService.QUARANTINE_FAILED);
        assertThat(jobs.calls).noneMatch(call -> call.startsWith("commit"));
    }

    @Test
    void aFailedFinalCommitFailsTheJobAndKeepsTheFiles() {
        jobs.commitFailure = new IllegalStateException("injected commit failure");

        assertThatThrownBy(() -> service().execute(DATASET)).isSameAs(jobs.commitFailure);

        assertThat(jobs.calls).last().asString().isEqualTo("fail STORING " + DefaultWorkflowService.COMMIT_FAILED);
    }

    @Test
    void ifRecordingTheFailureAlsoFailsTheJobIsLeftForReconciliation() {
        jobs.commitFailure = new IllegalStateException("injected commit failure");
        jobs.failFailure = new IllegalStateException("database still down");

        assertThatThrownBy(() -> service().execute(DATASET))
                .isSameAs(jobs.commitFailure)
                .satisfies(e -> assertThat(e.getSuppressed()).containsExactly(jobs.failFailure));
    }

    @Test
    void aRetryClaimsANewJobAndRunsTheSameSequence() {
        ExecutionResult result = service().retry(DATASET);

        assertThat(result.state()).isEqualTo(JobState.COMPLETED);
        assertThat(result.jobId()).isEqualTo(jobs.claim.jobId());
        assertThat(jobs.calls).first().isEqualTo("claimRetry");
        assertThat(jobs.calls).last().asString().startsWith("commitStored ");
    }

    @Test
    void anIneligibleRetryStartsNothing() {
        jobs.refuseClaim = true;

        assertThatThrownBy(() -> service().retry(DATASET)).isInstanceOf(JobConflictException.class);

        assertThat(jobs.calls).containsExactly("claimRetry");
        assertThat(storage.calls).isEmpty();
    }

    private DefaultWorkflowService service() {
        return new DefaultWorkflowService(new FakeUploads(), jobs, request -> validator.validate(request),
                request -> classifier.classify(request), storage, RUN, POLICY);
    }

    /** Records each call; refuses or fails on demand. */
    private static final class FakeJobs implements JobCommands {
        final List<String> calls = new ArrayList<>();
        JobClaim claim;
        boolean refuseClaim;
        RuntimeException commitFailure;
        RuntimeException failFailure;

        @Override
        public void claim(JobClaim claim) {
            calls.add("claim");
            assertThat(claim.owner()).isEqualTo(RUN);
            if (refuseClaim) {
                throw new JobConflictException(claim.datasetId());
            }
            this.claim = claim;
        }

        @Override
        public void claimRetry(JobClaim claim) {
            calls.add("claimRetry");
            assertThat(claim.owner()).isEqualTo(RUN);
            if (refuseClaim) {
                throw new JobConflictException(claim.datasetId());
            }
            this.claim = claim;
        }

        @Override
        public List<ProcessingJob> findInterrupted(ApplicationRunId current) {
            throw new UnsupportedOperationException();
        }

        @Override
        public JobClaim takeOver(ProcessingJob interrupted, ApplicationRunId owner) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void failForReview(JobClaim claim, JobState from, String safeDiagnostic) {
            throw new AssertionError("Execute never blocks a retry");
        }

        @Override
        public void advance(JobClaim claim, JobState from, JobState to) {
            assertThat(claim).isEqualTo(this.claim);
            calls.add("advance " + from + "->" + to);
        }

        @Override
        public void fail(JobClaim claim, JobState from, String safeDiagnostic) {
            assertThat(claim).isEqualTo(this.claim);
            calls.add("fail " + from + " " + safeDiagnostic);
            if (failFailure != null) {
                throw failFailure;
            }
        }

        @Override
        public void recordClassification(JobClaim claim, ClassificationProvenance provenance) {
            calls.add("classified " + provenance);
        }

        @Override
        public void commitStored(JobClaim claim, VerifiedCopy retained) {
            calls.add("commitStored " + retained);
            if (commitFailure != null) {
                throw commitFailure;
            }
        }

        @Override
        public Instant commitQuarantined(JobClaim claim, VerifiedCopy quarantined, List<String> issueCodes) {
            calls.add("commitQuarantined " + quarantined + " " + issueCodes);
            return Instant.EPOCH.plus(QUARANTINE_RETENTION);
        }

        @Override
        public Optional<ProcessingJob> find(UUID jobId) {
            throw new UnsupportedOperationException();
        }
    }

    /** One STAGED dataset. */
    private static final class FakeUploads implements UploadCommands {
        @Override
        public Optional<DatasetUpload> find(UUID datasetId) {
            Instant now = Instant.parse("2026-12-05T10:00:00Z");
            return Optional.of(new DatasetUpload(datasetId, "sales.csv", SIZE, UploadState.STAGED, UUID.randomUUID(),
                    RUN, new StagedUpload(STAGED, "sales.csv", SIZE, SHA), now, now));
        }

        @Override
        public void createInitialized(NewDataset dataset) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void claim(UploadClaim claim) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void commitStaged(UploadClaim claim, StagedUpload staged) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void release(UploadClaim claim) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void markRecoveryRequired(UploadClaim claim) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<UploadClaim> findInterrupted(ApplicationRunId current) {
            throw new UnsupportedOperationException();
        }
    }

    /** Copies succeed with the staged facts unless told otherwise; any deletion fails the test. */
    private static final class FakeStorage implements StorageService {
        final List<String> calls = new ArrayList<>();
        IOException transferFailure;
        IOException quarantineFailure;
        String transferSha = SHA;

        @Override
        public VerifiedTransferResult transfer(VerifiedTransferRequest request) throws IOException {
            calls.add("transfer " + request.destinationTier() + " from " + request.sourceReference().objectKey()
                    + " sha " + request.expectedSha256());
            if (transferFailure != null) {
                throw transferFailure;
            }
            return new VerifiedTransferResult(HOT_COPY, request.destinationTier(), SIZE, transferSha);
        }

        @Override
        public QuarantineResult quarantine(QuarantineRequest request) throws IOException {
            calls.add("quarantine from " + request.sourceReference().objectKey() + " sha " + request.expectedSha256());
            if (quarantineFailure != null) {
                throw quarantineFailure;
            }
            return new QuarantineResult(QUARANTINE_COPY, SIZE, SHA);
        }

        @Override
        public StagingResult stage(StagingRequest request, InputStream source) {
            throw new AssertionError("Execute never stages");
        }

        @Override
        public StorageReadResult open(StorageReadRequest request) {
            throw new AssertionError("the fake validator never reads");
        }

        @Override
        public CleanupResult cleanupStaging(StagingCleanupRequest request) {
            throw new AssertionError("Execute must never delete staging");
        }

        @Override
        public CleanupResult removeQuarantinedObject(QuarantineRemovalRequest request) {
            throw new AssertionError("Execute must never remove a quarantined object");
        }

        @Override
        public io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteResult write(io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteRequest request, java.io.InputStream source) {
            throw new UnsupportedOperationException("not used by these tests");
        }

        @Override
        public io.github.rakshitsharma0402.dataorbit.storage.api.CleanupResult remove(io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedRemovalRequest request) {
            throw new UnsupportedOperationException("not used by these tests");
        }

        @Override
        public io.github.rakshitsharma0402.dataorbit.storage.api.ObjectEvidence inspectObject(io.github.rakshitsharma0402.dataorbit.storage.api.ObjectInspectionRequest request) {
            throw new UnsupportedOperationException("not used by these tests");
        }

        @Override
        public StorageInspection inspect(StorageInspectionRequest request) {
            throw new AssertionError("Execute never inspects");
        }
    }
}
