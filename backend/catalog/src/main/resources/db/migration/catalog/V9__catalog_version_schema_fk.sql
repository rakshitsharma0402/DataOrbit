-- A version's schema is a registered schema of its workspace (specification 03, section 3.2; #104).
ALTER TABLE catalog_asset_versions
    ADD CONSTRAINT catalog_versions_schema_fk FOREIGN KEY (schema_id) REFERENCES formats_schemas;
