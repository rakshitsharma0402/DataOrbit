package io.github.rakshitsharma0402.dataorbit.execution.api;

/**
 * The states of a job (specification 04, section 2). A state is active while the job holds the
 * single active-job slot of its subject; terminal states never move.
 */
public enum JobState {
    QUEUED(true),
    RUNNING(true),
    RETRY_PENDING(true),
    RECOVERY_REQUIRED(true),
    SUCCEEDED(false),
    FAILED(false),
    CANCELLED(false);

    private final boolean active;

    JobState(boolean active) {
        this.active = active;
    }

    /** Whether a job in this state holds its subject's active-job slot. */
    public boolean active() {
        return active;
    }

    /** Whether no transition leaves this state. */
    public boolean terminal() {
        return !active;
    }

    /** Whether one of the transitions T1 to T13 goes from this state to {@code to}. */
    public boolean canMoveTo(JobState to) {
        return JobTransition.find(this, to).isPresent();
    }
}
