-- V2 M3 (#109): quality rule sets, reports and profiles (specification 03, section 3.8). Rule sets are
-- immutable revisions per asset; reports, rule results and profiles are recorded once per evaluation
-- and never edited. Results hold counts, metrics and line numbers only, never data values.

CREATE TABLE quality_rule_sets (
    rule_set_id  UUID        PRIMARY KEY,
    workspace_id UUID        NOT NULL REFERENCES identity_workspaces,
    asset_id     UUID        NOT NULL,
    revision     INTEGER     NOT NULL,
    created_by   UUID        REFERENCES identity_accounts,
    created_at   TIMESTAMPTZ NOT NULL,
    CONSTRAINT quality_rule_sets_asset_fk
        FOREIGN KEY (asset_id, workspace_id) REFERENCES catalog_assets (asset_id, workspace_id),
    CONSTRAINT quality_rule_sets_revision_positive CHECK (revision >= 1),
    CONSTRAINT quality_rule_sets_revision_unique UNIQUE (asset_id, revision),
    CONSTRAINT quality_rule_sets_id_workspace_unique UNIQUE (rule_set_id, workspace_id)
);

CREATE TABLE quality_rules (
    rule_id      UUID    PRIMARY KEY,
    rule_set_id  UUID    NOT NULL REFERENCES quality_rule_sets,
    position     INTEGER NOT NULL,
    rule_type    TEXT    NOT NULL,
    column_name  TEXT,
    parameters   JSONB   NOT NULL DEFAULT '{}'::jsonb,
    severity     TEXT    NOT NULL,
    CONSTRAINT quality_rules_type_known
        CHECK (rule_type IN ('NOT_NULL', 'UNIQUE', 'RANGE', 'PATTERN', 'ALLOWED_VALUES', 'ROW_COUNT')),
    CONSTRAINT quality_rules_severity_known CHECK (severity IN ('ERROR', 'WARNING')),
    CONSTRAINT quality_rules_column_needed CHECK ((rule_type = 'ROW_COUNT') = (column_name IS NULL)),
    CONSTRAINT quality_rules_column_length CHECK (char_length(column_name) BETWEEN 1 AND 1000),
    CONSTRAINT quality_rules_parameters_bounded CHECK (octet_length(parameters::text) <= 16384),
    CONSTRAINT quality_rules_position_unique UNIQUE (rule_set_id, position)
);

CREATE TABLE quality_reports (
    report_id    UUID        PRIMARY KEY,
    workspace_id UUID        NOT NULL REFERENCES identity_workspaces,
    version_id   UUID        NOT NULL,
    rule_set_id  UUID,
    job_id       UUID,
    outcome      TEXT        NOT NULL,
    rule_count   INTEGER     NOT NULL,
    failed_count INTEGER     NOT NULL,
    evaluated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT quality_reports_version_fk
        FOREIGN KEY (version_id, workspace_id) REFERENCES catalog_asset_versions (version_id, workspace_id),
    CONSTRAINT quality_reports_rule_set_fk
        FOREIGN KEY (rule_set_id, workspace_id) REFERENCES quality_rule_sets (rule_set_id, workspace_id),
    CONSTRAINT quality_reports_job_fk
        FOREIGN KEY (job_id, workspace_id) REFERENCES execution_jobs (job_id, workspace_id),
    CONSTRAINT quality_reports_outcome_known CHECK (outcome IN ('PASSED', 'FAILED', 'ERROR')),
    CONSTRAINT quality_reports_counts CHECK (rule_count >= 0 AND failed_count BETWEEN 0 AND rule_count),
    CONSTRAINT quality_reports_rules_need_set CHECK (rule_count = 0 OR rule_set_id IS NOT NULL)
);
CREATE INDEX quality_reports_by_version ON quality_reports (version_id, evaluated_at DESC);

CREATE TABLE quality_rule_results (
    report_id     UUID    NOT NULL REFERENCES quality_reports,
    rule_id       UUID    NOT NULL REFERENCES quality_rules,
    status        TEXT    NOT NULL,
    failing_count BIGINT  NOT NULL,
    metrics       JSONB   NOT NULL DEFAULT '{}'::jsonb,
    sample        JSONB   NOT NULL DEFAULT '[]'::jsonb,
    PRIMARY KEY (report_id, rule_id),
    CONSTRAINT quality_rule_results_status_known CHECK (status IN ('PASSED', 'FAILED', 'ERROR')),
    CONSTRAINT quality_rule_results_failing_not_negative CHECK (failing_count >= 0),
    CONSTRAINT quality_rule_results_metrics_bounded CHECK (octet_length(metrics::text) <= 4096),
    -- At most 20 failing line numbers; never data values.
    CONSTRAINT quality_rule_results_sample_bounded
        CHECK (jsonb_typeof(sample) = 'array' AND jsonb_array_length(sample) <= 20)
);

CREATE TABLE quality_profiles (
    version_id   UUID        PRIMARY KEY,
    workspace_id UUID        NOT NULL REFERENCES identity_workspaces,
    row_count    BIGINT      NOT NULL,
    columns      JSONB       NOT NULL,
    profiled_at  TIMESTAMPTZ NOT NULL,
    CONSTRAINT quality_profiles_version_fk
        FOREIGN KEY (version_id, workspace_id) REFERENCES catalog_asset_versions (version_id, workspace_id),
    CONSTRAINT quality_profiles_row_count_not_negative CHECK (row_count >= 0),
    CONSTRAINT quality_profiles_columns_array CHECK (jsonb_typeof(columns) = 'array'),
    CONSTRAINT quality_profiles_columns_bounded CHECK (octet_length(columns::text) <= 1048576)
);

CREATE TRIGGER quality_rule_sets_immutable BEFORE UPDATE OR DELETE ON quality_rule_sets
    FOR EACH ROW EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER quality_rules_immutable BEFORE UPDATE OR DELETE ON quality_rules
    FOR EACH ROW EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER quality_reports_append_only BEFORE UPDATE OR DELETE ON quality_reports
    FOR EACH ROW EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER quality_rule_results_append_only BEFORE UPDATE OR DELETE ON quality_rule_results
    FOR EACH ROW EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER quality_profiles_append_only BEFORE UPDATE OR DELETE ON quality_profiles
    FOR EACH ROW EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER quality_reports_no_truncate BEFORE TRUNCATE ON quality_reports
    FOR EACH STATEMENT EXECUTE FUNCTION reject_history_change();
