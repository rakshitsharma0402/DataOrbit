-- Schemas and schema changes (specification 03, section 3.3; #104).
-- A schema is immutable and shared by every version of a workspace with the same format and
-- fingerprint (SHA-256 of the canonical definition JSON). A change between consecutive versions of
-- an asset is recorded once, for the later version.

CREATE TABLE formats_schemas (
    schema_id     UUID        PRIMARY KEY,
    workspace_id  UUID        NOT NULL REFERENCES identity_workspaces,
    format_id     TEXT        NOT NULL,
    fingerprint   TEXT        NOT NULL,
    definition    JSONB       NOT NULL,
    column_count  INTEGER     NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL,
    CONSTRAINT formats_schemas_format_known CHECK (format_id IN ('csv', 'json', 'jsonl', 'parquet')),
    CONSTRAINT formats_schemas_fingerprint_format CHECK (fingerprint ~ '^[0-9a-f]{64}$'),
    CONSTRAINT formats_schemas_definition_object CHECK (jsonb_typeof(definition) = 'object'),
    CONSTRAINT formats_schemas_definition_size CHECK (octet_length(definition::text) <= 262144),
    CONSTRAINT formats_schemas_column_count CHECK (column_count BETWEEN 0 AND 1000)
);
CREATE UNIQUE INDEX formats_schemas_dedupe ON formats_schemas (workspace_id, format_id, fingerprint);

CREATE TABLE formats_schema_changes (
    change_id       UUID        PRIMARY KEY,
    workspace_id    UUID        NOT NULL REFERENCES identity_workspaces,
    asset_id        UUID        NOT NULL,
    from_version_id UUID        NOT NULL,
    to_version_id   UUID        NOT NULL,
    from_schema_id  UUID        NOT NULL REFERENCES formats_schemas,
    to_schema_id    UUID        NOT NULL REFERENCES formats_schemas,
    summary         JSONB       NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL,
    CONSTRAINT formats_schema_changes_from_version_fk FOREIGN KEY (from_version_id, workspace_id)
        REFERENCES catalog_asset_versions (version_id, workspace_id),
    CONSTRAINT formats_schema_changes_to_version_fk FOREIGN KEY (to_version_id, workspace_id)
        REFERENCES catalog_asset_versions (version_id, workspace_id),
    CONSTRAINT formats_schema_changes_distinct CHECK (from_schema_id <> to_schema_id),
    CONSTRAINT formats_schema_changes_versions_distinct CHECK (from_version_id <> to_version_id),
    CONSTRAINT formats_schema_changes_summary_object CHECK (jsonb_typeof(summary) = 'object')
);
CREATE UNIQUE INDEX formats_schema_changes_one_per_version ON formats_schema_changes (to_version_id);
CREATE INDEX formats_schema_changes_asset ON formats_schema_changes (asset_id, created_at);

-- Both are history: rows never change and are never deleted.
CREATE TRIGGER formats_schemas_immutable BEFORE UPDATE OR DELETE ON formats_schemas
    FOR EACH ROW EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER formats_schemas_no_truncate BEFORE TRUNCATE ON formats_schemas
    FOR EACH STATEMENT EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER formats_schema_changes_immutable BEFORE UPDATE OR DELETE ON formats_schema_changes
    FOR EACH ROW EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER formats_schema_changes_no_truncate BEFORE TRUNCATE ON formats_schema_changes
    FOR EACH STATEMENT EXECUTE FUNCTION reject_history_change();
