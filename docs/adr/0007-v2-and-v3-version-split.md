# ADR-0007: v2 is the core platform, v3 the final version

- Status: Accepted
- Date: 2026-12-12
- Book references: [v2 engineering book](../book/v2/DataOrbit-v2-Engineering-Book.md) sections 1.3, 2.6, 2.9, 9.2, 9.10; Appendix A entry 67

## Context

V1 (`v1.0.0`) is a local, single-user CSV ingestion and tiered-storage system. The product direction is a complete data platform: catalog, ingestion, formats, quality, pipelines, execution, lineage, governance, security and deployment. Building all of it as one major version would keep the project without a usable release for a long time, and an open-ended series of majors would never reach a finished product.

## Decision

- **v2 is the core platform.** It runs as one backend on a single machine or server, upgrades a V1 installation in place, and is complete when a workspace user can ingest a CSV, JSON or Parquet file, see its quality report, run a scheduled SQL pipeline on it, and follow the output back to its source in the lineage graph, after a V1 database and storage root have been migrated. Its milestones are M0 to M6 (book 9.2).
- **v3 is the final planned major version.** It adds external integrations and the developer ecosystem (visual editor, connectors, S3 storage, Spark adapter, streaming micro-batches, single sign-on, dashboards, SDK, CLI, plugins, hardened Compose with online backup), then freezes the public contracts. After `v3.0.0` only maintenance follows. There is no v4.
- The capability split between v2 and v3 is the table in book section 2.6.

## Alternatives considered

- **One large v2 with everything.** Rejected: no usable release for a long time and too many concurrent architectural changes (book 9.13).
- **Open-ended majors.** Rejected: the project should reach a defined end state.

## Consequences

- Every v2 design must leave room for its v3 extension (worker executor, plugins, S3 provider, visual editor) without building it.
- v3 starts with a contract freeze milestone that decides which v2 APIs and formats become permanent.

## Verification

The v2 completion scenario above is the end-to-end acceptance test of M6 (book 2.9, 9.9).
