package io.github.rakshitsharma0402.dataorbit.formats.api;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * What changed between the schemas of two consecutive versions of an asset.
 *
 * @param changeId      its ID
 * @param assetId       the asset
 * @param fromVersionId the earlier version
 * @param toVersionId   the later version
 * @param fromSchemaId  the earlier schema
 * @param toSchemaId    the later schema
 * @param summary       the added, removed, retyped and nullability-changed fields
 * @param createdAt     when it was recorded
 */
public record SchemaChange(UUID changeId, UUID assetId, UUID fromVersionId, UUID toVersionId, UUID fromSchemaId,
        UUID toSchemaId, Summary summary, Instant createdAt) {

    public SchemaChange {
        Objects.requireNonNull(changeId, "changeId");
        Objects.requireNonNull(summary, "summary");
    }

    /**
     * The difference between two schemas, by field name.
     *
     * @param added     fields only in the later schema, in its order
     * @param removed   fields only in the earlier schema, in its order
     * @param retyped   fields whose type changed
     * @param nullability fields whose nullability changed
     */
    public record Summary(List<SchemaField> added, List<SchemaField> removed, List<Retyped> retyped,
            List<NullabilityChanged> nullability) {

        public Summary {
            added = List.copyOf(added);
            removed = List.copyOf(removed);
            retyped = List.copyOf(retyped);
            nullability = List.copyOf(nullability);
        }

        /** Whether nothing changed but the order of fields. */
        public boolean empty() {
            return added.isEmpty() && removed.isEmpty() && retyped.isEmpty() && nullability.isEmpty();
        }
    }

    /** A field whose type changed. */
    public record Retyped(String name, FieldType from, FieldType to) {}

    /** A field that became nullable or stopped being nullable. */
    public record NullabilityChanged(String name, boolean from, boolean to) {}
}
