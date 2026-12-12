package io.github.rakshitsharma0402.dataorbit.web.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonSetter;

import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetState;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetType;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetView;
import io.github.rakshitsharma0402.dataorbit.catalog.api.DeletionResult;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionState;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionView;
import io.github.rakshitsharma0402.dataorbit.formats.api.FieldType;
import io.github.rakshitsharma0402.dataorbit.formats.api.RegisteredSchema;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaChange;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaField;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageTier;

/**
 * Request and response bodies of the {@code /api/v2} catalog endpoints. Responses never show object
 * keys or paths, only what a user needs (specification 05, section 2.3).
 */
public final class CatalogDtos {

    private CatalogDtos() {
    }

    /** {@code POST /api/v2/workspaces/{workspaceId}/assets}. */
    public record CreateAssetRequest(String name, AssetType type, String description, String ownerAccountId,
            List<String> tags) {
    }

    /**
     * {@code PATCH /api/v2/workspaces/{workspaceId}/assets/{assetId}} as a JSON Merge Patch: an absent
     * field is unchanged, {@code null} clears {@code description} or {@code ownerAccountId}.
     */
    public static final class UpdateAssetRequest {
        private String name;
        private boolean nameSet;
        private String description;
        private boolean descriptionSet;
        private String ownerAccountId;
        private boolean ownerSet;
        private List<String> tags;
        private boolean tagsSet;

        @JsonSetter("name")
        public void setName(String name) {
            this.name = name;
            this.nameSet = true;
        }

        @JsonSetter("description")
        public void setDescription(String description) {
            this.description = description;
            this.descriptionSet = true;
        }

        @JsonSetter("ownerAccountId")
        public void setOwnerAccountId(String ownerAccountId) {
            this.ownerAccountId = ownerAccountId;
            this.ownerSet = true;
        }

        @JsonSetter("tags")
        public void setTags(List<String> tags) {
            this.tags = tags;
            this.tagsSet = true;
        }

        public String name() {
            return name;
        }

        public boolean nameSet() {
            return nameSet;
        }

        public String description() {
            return description;
        }

        public boolean descriptionSet() {
            return descriptionSet;
        }

        public String ownerAccountId() {
            return ownerAccountId;
        }

        public boolean ownerSet() {
            return ownerSet;
        }

        public List<String> tags() {
            return tags;
        }

        public boolean tagsSet() {
            return tagsSet;
        }
    }

    /** An asset. {@code etag} is the value to send as {@code If-Match} when changing it. */
    public record Asset(String assetId, String name, AssetType type, String description, String ownerAccountId,
            List<String> tags, AssetState state, Integer latestVersionNumber, int availableVersions, Instant createdAt,
            Instant updatedAt, Instant deletedAt, String etag) {
        static Asset of(AssetView view) {
            return new Asset(view.assetId().toString(), view.name(), view.type(), view.description(),
                    view.owner() == null ? null : view.owner().toString(), view.tags(), view.state(),
                    view.latestVersionNumber(), view.availableVersions(), view.createdAt(), view.updatedAt(),
                    view.deletedAt(), ETags.of(view.updatedAt()));
        }
    }

    /** One version of an asset: what it holds and how it is stored, never where. */
    public record AssetVersion(String versionId, String assetId, int versionNumber, String formatId,
            Map<String, String> formatOptions, String schemaId, long sizeBytes, String sha256, StorageTier tier,
            String policyId, int policyRevision, String sourceJobId, VersionState state, Instant createdAt,
            String createdBy, Instant deletedAt, String deletedBy, Instant purgeAfter, Instant purgedAt) {
        static AssetVersion of(VersionView view) {
            return new AssetVersion(view.versionId().toString(), view.assetId().toString(), view.versionNumber(),
                    view.formatId(), view.formatOptions(), view.schemaId() == null ? null : view.schemaId().toString(),
                    view.sizeBytes(), view.sha256(), view.tier(), view.policyId().toString(), view.policyRevision(),
                    view.sourceJobId() == null ? null : view.sourceJobId().toString(), view.state(), view.createdAt(),
                    view.createdBy() == null ? null : view.createdBy().toString(), view.deletedAt(),
                    view.deletedBy() == null ? null : view.deletedBy().toString(), view.purgeAfter(), view.purgedAt());
        }
    }

    /** The answer to a deletion request ({@code 202}): the bytes stay until {@code purgeAfter}. */
    public record Deletion(int deletedVersions, Instant purgeAfter) {
        static Deletion of(DeletionResult result) {
            return new Deletion(result.deletedVersions(), result.purgeAfter());
        }
    }

    /** One field of a schema. */
    public record SchemaFieldBody(String name, FieldType type, boolean nullable) {
        static SchemaFieldBody of(SchemaField field) {
            return new SchemaFieldBody(field.name(), field.type(), field.nullable());
        }
    }

    /** A field whose type changed between two versions. */
    public record RetypedField(String name, FieldType from, FieldType to) {}

    /** A field whose nullability changed between two versions. */
    public record NullabilityChange(String name, boolean from, boolean to) {}

    /** What changed from the previous version's schema. */
    public record SchemaChangeBody(int fromVersionNumber, List<SchemaFieldBody> added, List<SchemaFieldBody> removed,
            List<RetypedField> retyped, List<NullabilityChange> nullability) {
        static SchemaChangeBody of(int fromVersionNumber, SchemaChange.Summary summary) {
            return new SchemaChangeBody(fromVersionNumber,
                    summary.added().stream().map(SchemaFieldBody::of).toList(),
                    summary.removed().stream().map(SchemaFieldBody::of).toList(),
                    summary.retyped().stream().map(r -> new RetypedField(r.name(), r.from(), r.to())).toList(),
                    summary.nullability().stream().map(n -> new NullabilityChange(n.name(), n.from(), n.to())).toList());
        }
    }

    /** A version's schema and, when it differs from the previous version's, what changed. */
    public record VersionSchema(String schemaId, String formatId, String fingerprint, List<SchemaFieldBody> fields,
            SchemaChangeBody change) {
        static VersionSchema of(RegisteredSchema schema, SchemaChangeBody change) {
            return new VersionSchema(schema.schemaId().toString(), schema.formatId(), schema.fingerprint(),
                    schema.schema().fields().stream().map(SchemaFieldBody::of).toList(), change);
        }
    }
}
