package io.github.rakshitsharma0402.dataorbit.execution.api;

import java.util.Objects;

/**
 * What a handler concludes from the evidence of an attempt whose owner run is gone, or when a review
 * asks it to look again (specification 04, section 7).
 */
public sealed interface Reconciliation {

    /**
     * Proven complete: the outputs exist with the expected checksums and only the final commit is
     * missing. {@code finalizer} records the handler's facts with T5.
     */
    static Reconciliation complete(Runnable finalizer) {
        return new Complete(finalizer);
    }

    /** Proven clean: no registered outputs, sources intact; the job may run again. */
    static Reconciliation clean() {
        return Clean.INSTANCE;
    }

    /** Anything else: the job waits for review, bytes preserved. */
    static Reconciliation uncertain(String failureCode, String safeDiagnostic) {
        return new Uncertain(failureCode, safeDiagnostic);
    }

    /** See {@link Reconciliation#complete}. */
    record Complete(Runnable finalizer) implements Reconciliation {
        public Complete {
            Objects.requireNonNull(finalizer, "finalizer");
        }
    }

    /** See {@link Reconciliation#clean}. */
    enum Clean implements Reconciliation { INSTANCE }

    /** See {@link Reconciliation#uncertain}. */
    record Uncertain(String failureCode, String safeDiagnostic) implements Reconciliation {
        public Uncertain {
            FailureCodes.check(failureCode, safeDiagnostic);
        }
    }
}
