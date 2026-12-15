package io.github.rakshitsharma0402.dataorbit.delivery.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;

/** Requests exports (specification 02, section 2.12). Permission {@code export.create}. */
public interface ExportCommands {

    /**
     * Requests an export of an available version: the export row and its {@code EXPORT} job commit in
     * one short transaction, with the event {@code delivery.export.requested}.
     */
    ExportView request(WorkspaceContext context, AssetId assetId, int versionNumber, ExportDestination destination);
}
