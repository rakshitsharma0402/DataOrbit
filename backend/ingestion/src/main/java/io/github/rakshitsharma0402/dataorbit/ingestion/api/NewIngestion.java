package io.github.rakshitsharma0402.dataorbit.ingestion.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import java.util.Map;
import java.util.Objects;

/**
 * An ingestion request to initialize.
 *
 * @param connectorId       the source connector, {@code file-upload} in v2
 * @param targetAssetId     an existing asset that gets a new version, or {@code null} for a new asset
 * @param targetAssetName   the new asset's name, or {@code null}: for a new asset it defaults to the file
 *                          name without its extension. Must be {@code null} when {@code targetAssetId} is set
 * @param originalFilename  the client's file name, untrusted metadata (at most 1,024 characters)
 * @param declaredSizeBytes the size the client will send, or {@code null}; checked against the upload limit
 * @param formatId          {@code csv}, {@code json}, {@code jsonl} or {@code parquet}, or {@code null} to
 *                          detect it from the file name's extension
 * @param formatOptions     the declared format options (the CSV dialect), possibly empty
 */
public record NewIngestion(String connectorId, AssetId targetAssetId, String targetAssetName, String originalFilename,
        Long declaredSizeBytes, String formatId, Map<String, String> formatOptions) {

    public NewIngestion {
        Objects.requireNonNull(connectorId, "connectorId");
        formatOptions = formatOptions == null ? Map.of() : Map.copyOf(formatOptions);
    }
}
