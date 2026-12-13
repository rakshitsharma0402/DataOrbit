-- V2 M3 (#108): lineage edges (specification 03, section 3.7). Ingestion records INGESTED_FROM in the
-- finalize transaction that registers the version; pipelines record DERIVED_FROM in M4. The query API
-- follows in M5. Edges are recorded once and never edited.

CREATE TABLE lineage_edges (
    edge_id             UUID        PRIMARY KEY,
    workspace_id        UUID        NOT NULL REFERENCES identity_workspaces,
    source_version_id   UUID,
    source_label        TEXT,
    target_version_id   UUID        NOT NULL,
    job_id              UUID        NOT NULL,
    relation            TEXT        NOT NULL,
    pipeline_version_id UUID,
    node_id             TEXT,
    recorded_at         TIMESTAMPTZ NOT NULL,
    CONSTRAINT lineage_edges_source_version_fk
        FOREIGN KEY (source_version_id, workspace_id) REFERENCES catalog_asset_versions (version_id, workspace_id),
    CONSTRAINT lineage_edges_target_version_fk
        FOREIGN KEY (target_version_id, workspace_id) REFERENCES catalog_asset_versions (version_id, workspace_id),
    CONSTRAINT lineage_edges_job_fk
        FOREIGN KEY (job_id, workspace_id) REFERENCES execution_jobs (job_id, workspace_id),
    CONSTRAINT lineage_edges_relation_known CHECK (relation IN ('INGESTED_FROM', 'DERIVED_FROM')),
    CONSTRAINT lineage_edges_source_present CHECK ((source_version_id IS NULL) <> (source_label IS NULL)),
    CONSTRAINT lineage_edges_not_self CHECK (source_version_id IS DISTINCT FROM target_version_id),
    CONSTRAINT lineage_edges_ingested_from_external
        CHECK (relation <> 'INGESTED_FROM' OR source_version_id IS NULL),
    CONSTRAINT lineage_edges_derived_needs_pipeline
        CHECK (relation <> 'DERIVED_FROM' OR (pipeline_version_id IS NOT NULL AND node_id IS NOT NULL
                                              AND source_version_id IS NOT NULL)),
    CONSTRAINT lineage_edges_source_label_length CHECK (char_length(source_label) BETWEEN 1 AND 1100),
    CONSTRAINT lineage_edges_node_id_length CHECK (char_length(node_id) BETWEEN 1 AND 200)
);
-- One edge per source, target and job; an external source counts once per target and job.
CREATE UNIQUE INDEX lineage_edges_unique
    ON lineage_edges (target_version_id, COALESCE(source_version_id, '00000000-0000-0000-0000-000000000000'::uuid), job_id);
CREATE INDEX lineage_edges_upstream ON lineage_edges (target_version_id);
CREATE INDEX lineage_edges_downstream ON lineage_edges (source_version_id) WHERE source_version_id IS NOT NULL;

CREATE TRIGGER lineage_edges_no_update_or_delete
    BEFORE UPDATE OR DELETE ON lineage_edges
    FOR EACH ROW EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER lineage_edges_no_truncate
    BEFORE TRUNCATE ON lineage_edges
    FOR EACH STATEMENT EXECUTE FUNCTION reject_history_change();
