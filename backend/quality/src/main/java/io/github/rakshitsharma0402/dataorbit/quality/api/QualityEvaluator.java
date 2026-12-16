package io.github.rakshitsharma0402.dataorbit.quality.api;

import io.github.rakshitsharma0402.dataorbit.formats.api.RecordReader;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.io.IOException;

/**
 * Evaluates rules and profiles a version in three regions (specification 02, section 2.4): read the
 * asset's current rule set, stream the records with no transaction open, then record the report and
 * profile inside the caller's finalize transaction.
 */
public interface QualityEvaluator {

    /**
     * Reads every record once, evaluating the asset's current rules (none for an asset that does not
     * exist yet) and profiling every column. Memory stays bounded whatever the file size. Closes the reader.
     *
     * @throws IOException if the records cannot be read
     */
    QualityEvaluation evaluate(WorkspaceContext context, AssetId assetId, RecordReader reader) throws IOException;

    /**
     * Starts an evaluation fed by the caller, for a reader that is already reading the records (the CSV
     * provider while it validates): reads the asset's current rules now (none for an asset that does
     * not exist yet), then takes the records one at a time. Memory stays bounded whatever the count.
     */
    Session start(WorkspaceContext context, AssetId assetId);

    /** An evaluation in progress. Not thread-safe; one stream of records in file order. */
    interface Session extends io.github.rakshitsharma0402.dataorbit.formats.api.FieldSink {

        /** Evaluates one record; the session keeps no reference to it. */
        void accept(io.github.rakshitsharma0402.dataorbit.formats.api.DataRecord record);

        /** The results, outcome and profile after the last record. */
        QualityEvaluation finish();
    }

    /**
     * Records the report, its rule results and the profile of the version, with
     * {@code quality.report.recorded} and, for a failed report, {@code quality.evaluation.failed}. Joins
     * the caller's transaction, which must also hold the version.
     *
     * @throws IllegalStateException if no transaction is active
     */
    ReportView record(WorkspaceContext context, AssetVersionId versionId, JobId jobId, QualityEvaluation evaluation);
}
