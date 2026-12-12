-- V2 M3 (#107): catalog_asset_versions.source_job_id was created in M2 without its foreign key,
-- because execution_jobs did not exist yet (specification 03, section 4). It does now.

ALTER TABLE catalog_asset_versions
    ADD CONSTRAINT catalog_versions_source_job_fk
    FOREIGN KEY (source_job_id, workspace_id) REFERENCES execution_jobs (job_id, workspace_id);
