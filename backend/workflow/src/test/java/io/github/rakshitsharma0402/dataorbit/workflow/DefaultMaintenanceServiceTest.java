package io.github.rakshitsharma0402.dataorbit.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.github.rakshitsharma0402.dataorbit.status.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.status.MaintenanceCommands;
import io.github.rakshitsharma0402.dataorbit.status.MaintenanceConflictException;
import io.github.rakshitsharma0402.dataorbit.status.MaintenanceTask;
import io.github.rakshitsharma0402.dataorbit.status.MaintenanceTaskType;
import io.github.rakshitsharma0402.dataorbit.status.ObjectLocation;
import io.github.rakshitsharma0402.dataorbit.storage.api.CleanupResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectCondition;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectEvidence;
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
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferResult;

/**
 * The maintenance runner with in-memory ports: what each storage answer leads to, and that nothing
 * is ever removed on a blocked path (handbook chapters 13, 18 and 29; MNT-01, MNT-02).
 */
class DefaultMaintenanceServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");
    private static final ApplicationRunId RUN = ApplicationRunId.random();
    private static final UUID DATASET = UUID.randomUUID();
    private static final String SHA = "ab".repeat(32);
    private static final ObjectLocation STAGED = new ObjectLocation("local", "staging/" + DATASET + "/a.csv");
    private static final ObjectLocation HOT = new ObjectLocation("local", "hot/" + DATASET + "/" + DATASET + ".csv");
    private static final ObjectLocation QUARANTINE =
            new ObjectLocation("local", "quarantine/" + DATASET + "/" + DATASET + ".csv");

    private final FakeTasks tasks = new FakeTasks();
    private final FakeStorage storage = new FakeStorage();

    @Test
    void aStagingCleanupRemovesTheVerifiedSourceAndCompletes() {
        tasks.due.add(cleanup(1));

        MaintenanceReport report = service().runDue();

        assertThat(report).isEqualTo(new MaintenanceReport(1, 0, 0, 0));
        assertThat(storage.calls).containsExactly("cleanupStaging " + STAGED.objectKey() + " keeping " + HOT.objectKey());
        assertThat(tasks.outcomes).containsExactly("completeStagingCleanup");
    }

    @Test
    void aRefusedCleanupIsBlockedAndNotRetried() {
        tasks.due.add(cleanup(1));
        storage.cleanupFailure = new StorageException(StorageFailure.CHECKSUM_MISMATCH, "retained copy differs");

        assertThat(service().runDue()).isEqualTo(new MaintenanceReport(0, 0, 1, 0));
        assertThat(tasks.outcomes).containsExactly("block " + DefaultMaintenanceService.CLEANUP_REFUSED);
    }

    @Test
    void aTransientFailureIsRetriedWithAGrowingDelayThenBlocked() {
        storage.cleanupFailure = new IOException("disk busy");
        tasks.due.add(cleanup(1));
        tasks.due.add(cleanup(3));
        tasks.due.add(cleanup(DefaultMaintenanceService.MAX_ATTEMPTS));

        assertThat(service().runDue()).isEqualTo(new MaintenanceReport(0, 2, 1, 0));
        assertThat(tasks.outcomes).containsExactly(
                "retryLater " + DefaultMaintenanceService.TRANSIENT_FAILURE + " at " + NOW.plus(Duration.ofMinutes(1)),
                "retryLater " + DefaultMaintenanceService.TRANSIENT_FAILURE + " at " + NOW.plus(Duration.ofMinutes(4)),
                "block " + DefaultMaintenanceService.GAVE_UP);
        assertThat(DefaultMaintenanceService.retryDelay(30)).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void mnt01_anExpiryNeverRunsBeforeItsPersistedInstant() {
        Instant expiry = NOW.plusNanos(1_000);
        tasks.due.add(expiry(expiry, false, false));

        assertThat(service().runDue()).isEqualTo(new MaintenanceReport(0, 1, 0, 0));
        assertThat(tasks.outcomes).containsExactly("retryLater " + DefaultMaintenanceService.EXPIRY_NOT_DUE + " at " + expiry);
        assertThat(storage.calls).isEmpty();
    }

    @Test
    void mnt01_anExpiryRunsExactlyAtItsPersistedInstant() {
        tasks.due.add(expiry(NOW, false, false));
        storage.evidence = new ObjectEvidence(reference(QUARANTINE), ObjectCondition.FINALIZED, 10L, SHA, null);

        assertThat(service().runDue()).isEqualTo(new MaintenanceReport(1, 0, 0, 0));
        assertThat(storage.calls).containsExactly("inspect", "removeQuarantinedObject " + QUARANTINE.objectKey());
        assertThat(tasks.outcomes).containsExactly("completeQuarantineExpiry");
    }

    @Test
    void anExpiryWaitsForTheDatasetsStagingCleanup() {
        tasks.due.add(expiry(NOW.minusSeconds(1), true, false));

        assertThat(service().runDue()).isEqualTo(new MaintenanceReport(0, 1, 0, 0));
        assertThat(tasks.outcomes).containsExactly("retryLater " + DefaultMaintenanceService.WAITING_FOR_STAGING_CLEANUP
                + " at " + NOW.plus(DefaultMaintenanceService.WAIT_FOR_STAGING_CLEANUP));
        assertThat(storage.calls).isEmpty();
    }

    @Test
    void anObjectWithAnotherChecksumIsKeptAndTheExpiryBlocked() {
        tasks.due.add(expiry(NOW, false, false));
        storage.evidence = new ObjectEvidence(reference(QUARANTINE), ObjectCondition.FINALIZED, 10L, "cd".repeat(32), null);

        assertThat(service().runDue()).isEqualTo(new MaintenanceReport(0, 0, 1, 0));
        assertThat(storage.calls).containsExactly("inspect");
        assertThat(tasks.outcomes).containsExactly("block " + DefaultMaintenanceService.EXPIRY_OBJECT_UNCLEAR);
    }

    @Test
    void unreadableOrTemporaryEvidenceBlocksTheExpiry() {
        for (ObjectCondition unclear : List.of(ObjectCondition.UNREADABLE, ObjectCondition.TEMPORARY)) {
            FakeTasks own = new FakeTasks();
            FakeStorage store = new FakeStorage();
            own.due.add(expiry(NOW, false, false));
            store.evidence = new ObjectEvidence(reference(QUARANTINE), unclear, null, null, null);

            new DefaultMaintenanceService(own, store, RUN, Clock.fixed(NOW, ZoneOffset.UTC)).runDue();

            assertThat(store.calls).as("%s", unclear).containsExactly("inspect");
            assertThat(own.outcomes).containsExactly("block " + DefaultMaintenanceService.EXPIRY_OBJECT_UNCLEAR);
        }
    }

    @Test
    void mnt02_aMissingObjectWithoutRecordedIntentIsNeverMarkedExpired() {
        tasks.due.add(expiry(NOW, false, false));
        storage.evidence = new ObjectEvidence(reference(QUARANTINE), ObjectCondition.MISSING, null, null, null);

        assertThat(service().runDue()).isEqualTo(new MaintenanceReport(0, 0, 1, 0));
        assertThat(tasks.outcomes).containsExactly("block " + DefaultMaintenanceService.EXPIRY_OBJECT_MISSING);
    }

    @Test
    void mnt02_aResumedExpiryWhoseObjectIsGoneFinishesTheMetadataOnly() {
        tasks.interrupted.add(expiry(NOW, false, true));
        storage.evidence = new ObjectEvidence(reference(QUARANTINE), ObjectCondition.MISSING, null, null, null);

        assertThat(service().runDue()).isEqualTo(new MaintenanceReport(1, 0, 0, 0));
        assertThat(storage.calls).containsExactly("inspect");
        assertThat(tasks.outcomes).containsExactly("completeQuarantineExpiry");
    }

    @Test
    void aResumedExpiryWhoseObjectIsStillThereRemovesItThenCompletes() {
        tasks.interrupted.add(expiry(NOW, false, true));
        storage.evidence = new ObjectEvidence(reference(QUARANTINE), ObjectCondition.FINALIZED, 10L, SHA, null);

        assertThat(service().runDue()).isEqualTo(new MaintenanceReport(1, 0, 0, 0));
        assertThat(storage.calls).containsExactly("inspect", "removeQuarantinedObject " + QUARANTINE.objectKey());
    }

    @Test
    void anOutcomeThatCannotBeRecordedIsCountedAsAConflict() {
        tasks.due.add(cleanup(1));
        tasks.conflictOnComplete = true;

        assertThat(service().runDue()).isEqualTo(new MaintenanceReport(0, 0, 0, 1));
    }

    @Test
    void fullBatchesAreClaimedUntilNoneRemain() {
        for (int i = 0; i < DefaultMaintenanceService.BATCH_SIZE + 3; i++) {
            tasks.due.add(cleanup(1));
        }

        assertThat(service().runDue().completed()).isEqualTo(DefaultMaintenanceService.BATCH_SIZE + 3);
        assertThat(tasks.claims).isEqualTo(2);
    }

    private DefaultMaintenanceService service() {
        return new DefaultMaintenanceService(tasks, storage, RUN, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static MaintenanceTask cleanup(int attempt) {
        return new MaintenanceTask(UUID.randomUUID(), DATASET, MaintenanceTaskType.STAGING_CLEANUP, RUN, STAGED, SHA,
                attempt, HOT, null, true, false);
    }

    private static MaintenanceTask expiry(Instant expiresAt, boolean stagingOpen, boolean resumed) {
        return new MaintenanceTask(UUID.randomUUID(), DATASET, MaintenanceTaskType.QUARANTINE_EXPIRY, RUN, QUARANTINE,
                SHA, 1, QUARANTINE, expiresAt, stagingOpen, resumed);
    }

    private static StorageReference reference(ObjectLocation location) {
        return new StorageReference(location.provider(), location.objectKey());
    }

    private static final class FakeTasks implements MaintenanceCommands {
        final List<MaintenanceTask> interrupted = new ArrayList<>();
        final List<MaintenanceTask> due = new ArrayList<>();
        final List<String> outcomes = new ArrayList<>();
        boolean conflictOnComplete;
        int claims;

        @Override
        public List<MaintenanceTask> reclaimInterrupted(ApplicationRunId owner, Instant now) {
            List<MaintenanceTask> taken = List.copyOf(interrupted);
            interrupted.clear();
            return taken;
        }

        @Override
        public List<MaintenanceTask> claimDue(ApplicationRunId owner, Instant now, int limit) {
            claims++;
            List<MaintenanceTask> batch = new ArrayList<>(due.subList(0, Math.min(limit, due.size())));
            due.removeAll(batch);
            return batch;
        }

        @Override
        public void completeStagingCleanup(MaintenanceTask task, Instant now) {
            if (conflictOnComplete) {
                throw new MaintenanceConflictException(task.taskId());
            }
            outcomes.add("completeStagingCleanup");
        }

        @Override
        public void completeQuarantineExpiry(MaintenanceTask task, Instant now) {
            outcomes.add("completeQuarantineExpiry");
        }

        @Override
        public void retryLater(MaintenanceTask task, String safeError, Instant dueAt, Instant now) {
            outcomes.add("retryLater " + safeError + " at " + dueAt);
        }

        @Override
        public void block(MaintenanceTask task, String safeError, Instant now) {
            outcomes.add("block " + safeError);
        }
    }

    /** Answers as told; records every call. */
    private static final class FakeStorage implements StorageService {
        final List<String> calls = new ArrayList<>();
        IOException cleanupFailure;
        ObjectEvidence evidence;

        @Override
        public CleanupResult cleanupStaging(StagingCleanupRequest request) throws IOException {
            calls.add("cleanupStaging " + request.stagedReference().objectKey() + " keeping "
                    + request.retainedReference().objectKey());
            if (cleanupFailure != null) {
                throw cleanupFailure;
            }
            return CleanupResult.REMOVED;
        }

        @Override
        public CleanupResult removeQuarantinedObject(QuarantineRemovalRequest request) {
            calls.add("removeQuarantinedObject " + request.quarantineReference().objectKey());
            return CleanupResult.REMOVED;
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
            calls.add("inspect");
            return new StorageInspection(request.datasetId(), List.of(evidence));
        }

        @Override
        public StagingResult stage(StagingRequest request, InputStream source) {
            throw new AssertionError("maintenance never stages");
        }

        @Override
        public StorageReadResult open(StorageReadRequest request) {
            throw new AssertionError("maintenance never reads");
        }

        @Override
        public VerifiedTransferResult transfer(VerifiedTransferRequest request) {
            throw new AssertionError("maintenance never copies");
        }

        @Override
        public QuarantineResult quarantine(QuarantineRequest request) {
            throw new AssertionError("maintenance never quarantines");
        }
    }
}
