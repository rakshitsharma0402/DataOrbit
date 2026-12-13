# Architecture Decision Records

ADRs record decisions made while implementing DataOrbit. They are numbered, short, and never rewritten after acceptance: a later decision supersedes an earlier one by adding a new ADR and marking the old one `Superseded by ADR-NNNN`.

**Scope.** The engineering handbook (`docs/book/`) is the approved architecture baseline for V1, and the v2 engineering book (`docs/book/v2/`) for v2. ADR-0007 to ADR-0016 record the v2 decisions of the book's Appendix A, entries 67 to 76; ADR-0017 records the v2 module layout chosen in V2 M0; ADR-0018 the v2 storage contract (V2 M2); ADR-0019 the ingestion upload objects (V2 M3). ADRs cover choices the handbook explicitly leaves to implementation time (persistence technology, ownership mechanism, attribution mechanism, parser selection, version mapping). An ADR must not change an approved invariant. If a change would alter one, label the work `architecture change` and review it before implementing, as the GitHub Engineering Standard requires.

| ADR | Title | Status |
|---|---|---|
| [0001](0001-persistence-with-jdbcclient-and-flyway.md) | Persistence with Spring `JdbcClient` and Flyway | Accepted |
| [0002](0002-exclusive-runtime-ownership-via-advisory-lock.md) | Exclusive runtime ownership via PostgreSQL advisory lock | Accepted |
| [0003](0003-upload-attempt-attribution-in-object-key.md) | Upload attempt attribution through the object key | Accepted |
| [0004](0004-csv-parser-selection-deferred-to-milestone-3.md) | CSV parser selection deferred to Milestone 3 | Accepted (outcome: FastCSV 4.4.1) |
| [0005](0005-versioning-and-release-mapping.md) | Versioning and release mapping | Accepted |
| [0006](0006-java-25-baseline.md) | Java 25 as the development baseline | Accepted |
| [0007](0007-v2-and-v3-version-split.md) | v2 is the core platform, v3 the final version | Accepted |
| [0008](0008-pipeline-definitions-in-yaml-and-json.md) | Pipeline definitions in YAML and JSON with one schema | Accepted |
| [0009](0009-embedded-duckdb-for-pipeline-sql.md) | Embedded DuckDB for pipeline SQL; PostgreSQL for metadata | Accepted |
| [0010](0010-release-tags-for-v2.md) | Only `v2.0.0` is tagged for v2 | Accepted |
| [0011](0011-api-v2-replaces-api-v1.md) | `/api/v2` replaces `/api/v1` after a verified migration | Accepted |
| [0012](0012-no-user-code-in-v2.md) | No user-written code runs in v2 | Accepted |
| [0013](0013-tls-reverse-proxy-in-compose.md) | TLS through a reverse proxy in the v2 Docker Compose package | Accepted |
| [0014](0014-new-design-system-and-ui-per-milestone.md) | New design system and application shell in M1, screens per milestone | Accepted |
| [0015](0015-resolving-v1-limitations-in-v2.md) | How v2 resolves the V1 known limitations | Accepted |
| [0016](0016-no-tool-attribution.md) | No tool attribution in the project | Accepted |
| [0017](0017-v2-module-layout-and-table-ownership.md) | v2 module layout and table ownership | Accepted |
| [0018](0018-storage-contract-v2.md) | Storage contract v2: workspace objects and verified removal | Accepted |
| [0019](0019-ingestion-upload-objects.md) | Ingestion upload objects in the workspace layout | Accepted |

## Template

```markdown
# ADR-NNNN: Title

- Status: Proposed | Accepted | Superseded by ADR-NNNN
- Date: YYYY-MM-DD
- Handbook references: chapters or sections this touches

## Context
## Decision
## Alternatives considered
## Consequences
## Verification
```
