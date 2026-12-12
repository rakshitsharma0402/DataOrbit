package io.github.rakshitsharma0402.dataorbit.catalog.api;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageTier;

/**
 * A version to register: bytes already written and verified through {@code storage-api}
 * (specification 02, section 2.2). It never carries a path.
 *
 * @param versionId      the version's ID, chosen before its bytes were written (it is part of the object key)
 * @param reference      where its bytes are
 * @param sizeBytes      the size measured while writing
 * @param sha256         the SHA-256 measured while writing
 * @param tier           the tier the classification policy chose for the size
 * @param policyId       the policy revision that chose it
 * @param policyRevision that revision's number
 * @param formatId       {@code csv}, {@code json}, {@code jsonl} or {@code parquet}
 * @param formatOptions  the format's options to record (the CSV dialect), possibly empty
 * @param schemaId       the registered schema, or {@code null}
 * @param sourceJobId    the operation that created it, or {@code null}
 */
public record VersionRegistration(AssetVersionId versionId, StorageReference reference, long sizeBytes, String sha256,
        StorageTier tier, UUID policyId, int policyRevision, String formatId, Map<String, String> formatOptions,
        UUID schemaId, JobId sourceJobId) {

    public VersionRegistration {
        Objects.requireNonNull(versionId, "versionId");
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(sha256, "sha256");
        Objects.requireNonNull(tier, "tier");
        Objects.requireNonNull(policyId, "policyId");
        Objects.requireNonNull(formatId, "formatId");
        formatOptions = formatOptions == null ? Map.of() : Map.copyOf(formatOptions);
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative");
        }
        if (!sha256.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("sha256 must be 64 lowercase hexadecimal characters");
        }
        if (policyRevision < 1) {
            throw new IllegalArgumentException("policyRevision must be positive");
        }
    }
}
