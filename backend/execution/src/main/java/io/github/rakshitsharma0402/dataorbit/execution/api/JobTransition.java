package io.github.rakshitsharma0402.dataorbit.execution.api;

import java.util.Optional;

/**
 * The only allowed job transitions, T1 to T13 of specification 04, section 3. Any pair of states not
 * listed here is forbidden, and the implementation never performs it.
 */
public enum JobTransition {
    T1_CREATE(null, JobState.QUEUED, "JOB_CREATED"),
    T2_CLAIM(JobState.QUEUED, JobState.RUNNING, "JOB_STARTED"),
    T3_CANCEL_QUEUED(JobState.QUEUED, JobState.CANCELLED, "JOB_CANCELLED"),
    T4_STEP(JobState.RUNNING, JobState.RUNNING, "JOB_STEP_CHANGED"),
    T5_SUCCEED(JobState.RUNNING, JobState.SUCCEEDED, "JOB_SUCCEEDED"),
    T6_RETRY(JobState.RUNNING, JobState.RETRY_PENDING, "JOB_RETRY_SCHEDULED"),
    T7_FAIL(JobState.RUNNING, JobState.FAILED, "JOB_FAILED"),
    T8_CANCEL_RUNNING(JobState.RUNNING, JobState.CANCELLED, "JOB_CANCELLED"),
    T9_RECOVERY_REQUIRED(JobState.RUNNING, JobState.RECOVERY_REQUIRED, "JOB_RECOVERY_REQUIRED"),
    T10_REQUEUE(JobState.RETRY_PENDING, JobState.QUEUED, "JOB_REQUEUED"),
    T11_CANCEL_RETRY_PENDING(JobState.RETRY_PENDING, JobState.CANCELLED, "JOB_CANCELLED"),
    T12_REVIEW_RETRY(JobState.RECOVERY_REQUIRED, JobState.QUEUED, "JOB_REVIEW_RETRIED"),
    T13_REVIEW_CLOSE(JobState.RECOVERY_REQUIRED, JobState.FAILED, "JOB_REVIEW_CLOSED");

    private final JobState from;
    private final JobState to;
    private final String eventType;

    JobTransition(JobState from, JobState to, String eventType) {
        this.from = from;
        this.to = to;
        this.eventType = eventType;
    }

    /** The state the job leaves, or {@code null} for creation. */
    public JobState from() {
        return from;
    }

    /** The state the job enters. */
    public JobState to() {
        return to;
    }

    /** The job event recorded in {@code execution_job_events}. */
    public String eventType() {
        return eventType;
    }

    /** The transition from {@code from} ({@code null} for creation) to {@code to}, if one is allowed. */
    public static Optional<JobTransition> find(JobState from, JobState to) {
        for (JobTransition transition : values()) {
            if (transition.from == from && transition.to == to) {
                return Optional.of(transition);
            }
        }
        return Optional.empty();
    }
}
