package io.github.rakshitsharma0402.dataorbit.status;

import java.util.Objects;
import java.util.Set;

/**
 * Where one processing job (one Execute attempt) stands (handbook chapters 11 and 24). A separate
 * dimension from the upload state and the dataset disposition: an invalid file that is safely
 * quarantined still ends in COMPLETED.
 *
 * <p>The five non-terminal states are <em>active</em>: the partial unique index
 * {@code one_active_job_per_dataset} allows at most one active job per dataset.
 */
public enum JobState {
    /** Claimed; no step has started yet. */
    PENDING,
    /** Reading the staged file through the validator. */
    VALIDATING,
    /** The file is valid; choosing its storage tier. */
    CLASSIFYING,
    /** Copying the valid file to its tier and verifying the copy. */
    STORING,
    /** The file is invalid; copying it to quarantine and verifying the copy. */
    QUARANTINING,
    /** Processing finished: the file is stored or quarantined. Terminal. */
    COMPLETED,
    /** An operational failure stopped processing; staging is kept. Terminal. */
    FAILED;

    /** Whether a job in this state still holds the dataset's single active-job slot. */
    public boolean isActive() {
        return this != COMPLETED && this != FAILED;
    }

    /** Whether no further transition can leave this state. */
    public boolean isTerminal() {
        return !isActive();
    }

    /**
     * Whether a job may move from this state straight to {@code next}. The valid branch is
     * PENDING → VALIDATING → CLASSIFYING → STORING → COMPLETED; the invalid branch is VALIDATING →
     * QUARANTINING → COMPLETED. Any active state may move to FAILED. Terminal states never move.
     */
    public boolean canMoveTo(JobState next) {
        Objects.requireNonNull(next, "next");
        if (isTerminal()) {
            return false;
        }
        if (next == FAILED) {
            return true;
        }
        return switch (this) {
            case PENDING -> next == VALIDATING;
            case VALIDATING -> Set.of(CLASSIFYING, QUARANTINING).contains(next);
            case CLASSIFYING -> next == STORING;
            case STORING, QUARANTINING -> next == COMPLETED;
            case COMPLETED, FAILED -> false;
        };
    }
}
