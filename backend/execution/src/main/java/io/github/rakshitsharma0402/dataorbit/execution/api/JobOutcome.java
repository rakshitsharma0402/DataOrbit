package io.github.rakshitsharma0402.dataorbit.execution.api;

import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * How an attempt ended, as its {@link JobHandler} reports it. Execution records it in one short
 * transaction fenced on job, attempt and owner run.
 */
public sealed interface JobOutcome {

    /**
     * The work is done (T5). {@code finalizer} records the handler's own facts (version, lineage
     * edge, cleanup task, events) in the same transaction as the job's transition, so all commit or
     * none does. If the transition is refused because a cancel committed first, execution calls
     * {@code discardOutputs}: it removes the attempt's unregistered outputs and answers whether they
     * are proven gone (then T8, otherwise T9).
     */
    static JobOutcome succeeded(Runnable finalizer, BooleanSupplier discardOutputs) {
        return new Succeeded(finalizer, discardOutputs);
    }

    /**
     * An operational failure with clean evidence: no registered output, sources intact. Retryable
     * failures get another attempt while attempts are left (T6), otherwise the job fails (T7).
     */
    static JobOutcome failed(String failureCode, String safeDiagnostic, boolean retryable) {
        return new Failed(failureCode, safeDiagnostic, retryable);
    }

    /**
     * The attempt stopped at a safe point because {@link JobRun#stopRequested()} asked it to, and its
     * partial outputs are removed or were never written. A cancel ends the job (T8); a timeout is a
     * retryable failure (T6 or T7).
     */
    static JobOutcome stopped() {
        return Stopped.INSTANCE;
    }

    /** The outcome cannot be proven from the evidence (T9). Bytes are preserved. */
    static JobOutcome uncertain(String failureCode, String safeDiagnostic) {
        return new Uncertain(failureCode, safeDiagnostic);
    }

    /** See {@link JobOutcome#succeeded}. */
    record Succeeded(Runnable finalizer, BooleanSupplier discardOutputs) implements JobOutcome {
        public Succeeded {
            Objects.requireNonNull(finalizer, "finalizer");
            Objects.requireNonNull(discardOutputs, "discardOutputs");
        }
    }

    /** See {@link JobOutcome#failed}. */
    record Failed(String failureCode, String safeDiagnostic, boolean retryable) implements JobOutcome {
        public Failed {
            FailureCodes.check(failureCode, safeDiagnostic);
        }
    }

    /** See {@link JobOutcome#stopped}. */
    enum Stopped implements JobOutcome { INSTANCE }

    /** See {@link JobOutcome#uncertain}. */
    record Uncertain(String failureCode, String safeDiagnostic) implements JobOutcome {
        public Uncertain {
            FailureCodes.check(failureCode, safeDiagnostic);
        }
    }
}
