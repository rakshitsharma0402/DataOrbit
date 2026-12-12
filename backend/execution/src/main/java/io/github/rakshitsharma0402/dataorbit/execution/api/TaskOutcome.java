package io.github.rakshitsharma0402.dataorbit.execution.api;

import java.util.Objects;

/**
 * What a {@link TaskHandler} found. Execution records it in a short transaction fenced on the task's
 * claim, together with the handler's own facts for a completed task.
 */
public sealed interface TaskOutcome {

    /**
     * The work is done. {@code finalizer} records the owning domain's facts (for example a version
     * marked purged and its event); it runs in the same transaction that marks the task completed, so
     * both commit or neither does.
     */
    static TaskOutcome completed(Runnable finalizer) {
        return new Completed(finalizer);
    }

    /** A transient failure: the task runs again later. The reason is safe text for operators. */
    static TaskOutcome retry(String safeReason) {
        return new Retry(safeReason);
    }

    /**
     * The evidence is uncertain or contradicts the records: the task stops and waits for review, and
     * nothing is removed (V1 rule: never delete on uncertain evidence).
     */
    static TaskOutcome blocked(String safeReason) {
        return new Blocked(safeReason);
    }

    /** See {@link TaskOutcome#completed}. */
    record Completed(Runnable finalizer) implements TaskOutcome {
        public Completed {
            Objects.requireNonNull(finalizer, "finalizer");
        }
    }

    /** See {@link TaskOutcome#retry}. */
    record Retry(String safeReason) implements TaskOutcome {
        public Retry {
            Objects.requireNonNull(safeReason, "safeReason");
        }
    }

    /** See {@link TaskOutcome#blocked}. */
    record Blocked(String safeReason) implements TaskOutcome {
        public Blocked {
            Objects.requireNonNull(safeReason, "safeReason");
        }
    }
}
