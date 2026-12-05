package io.github.rakshitsharma0402.dataorbit.status;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Transactional commands for a dataset's upload lifecycle (handbook chapters 07, 12, 13 and 27).
 *
 * <p>Each command is one short transaction. Every state change is a conditional update on the
 * dataset, its expected upload state and, after the claim, the claim's attempt and run owner; it
 * succeeds only if exactly one row changed. The state change and its processing event commit
 * together or not at all (decision BB). A command that cannot apply changes nothing and throws
 * {@link DatasetNotFoundException} or {@link UploadConflictException} (decision BC).
 */
public interface UploadCommands {

    /** Creates the dataset in INITIALIZED with no claim. */
    void createInitialized(NewDataset dataset);

    /**
     * INITIALIZED with no active attempt → UPLOADING owned by the claim. Of concurrent claims for
     * one dataset, exactly one succeeds.
     */
    void claim(UploadClaim claim);

    /** UPLOADING owned by this claim → STAGED with the verified staging facts. */
    void commitStaged(UploadClaim claim, StagedUpload staged);

    /**
     * UPLOADING owned by this claim → INITIALIZED with the claim cleared, so a fresh attempt can
     * start from byte zero. Only for an attempt that provably left no staged object.
     */
    void release(UploadClaim claim);

    /** UPLOADING owned by this claim → RECOVERY_REQUIRED, keeping the attempt for reconciliation. */
    void markRecoveryRequired(UploadClaim claim);

    /**
     * The UPLOADING claims whose run owner is not {@code current}: uploads an earlier run left
     * unfinished (handbook chapter 18). Read-only.
     */
    List<UploadClaim> findInterrupted(ApplicationRunId current);

    /** The dataset's committed upload facts, if it exists. */
    Optional<DatasetUpload> find(UUID datasetId);
}
