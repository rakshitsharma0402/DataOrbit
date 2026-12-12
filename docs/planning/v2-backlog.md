# V2 implementation backlog (M1 to M6)

The backlog that V2 Milestone 0 produced from the [v2 engineering book](../book/v2/DataOrbit-v2-Engineering-Book.md), sections 9.4 to 9.9, and the [v2 design specifications](../design/v2/README.md). Each issue covers one capability, is sized for one pull request or a short series of them, and has testable acceptance criteria. The GitHub issues are the live record; this page is the overview as created on 2026-12-12 (#93).

Sizes: S (a few days), M (about a week), L (more than a week, usually split into several pull requests). Every issue is on the "DataOrbit V2 Development" project board.

## M1 — Platform Kernel and Workspaces

| Issue | Title | Size | Depends on |
|---|---|---|---|
| #96 | [TASK] V2 module skeleton, boundary checks and platform foundations | L | none |
| #97 | [FEATURE] Accounts, sessions, workspaces and roles | L | #96 |
| #98 | [FEATURE] /api/v2 foundation with OpenAPI, outbox events and WebSocket | L | #96, #97 |
| #99 | [FEATURE] Design system and application shell | L | #97, #98 |
| #100 | [TASK] M1 acceptance evidence | S | #96, #98, #99 |

**Acceptance evidence** (book 9.12; issue #100):

- A test signs in, selects a workspace, receives a live update and cannot read another workspace's resources
- Security tests for sessions, CSRF, rate limiting and error bodies pass
- Documentation (setup, README, working agreement) describes the v2 commands
- Operational notes: new settings and the first administrator setup are documented

## M2 — Asset Catalog, Storage and Formats

| Issue | Title | Size | Depends on |
|---|---|---|---|
| #101 | [FEATURE] Storage contract v2 with workspace-prefixed keys | M | none |
| #102 | [FEATURE] Catalog: assets, versions, metadata search and deletion with retention | L | #100, #101 |
| #103 | [FEATURE] Format providers: CSV with dialects, JSON, JSON Lines and Parquet | L | #96 |
| #104 | [FEATURE] Schema detection, registration and change detection | M | #102, #103 |
| #105 | [FEATURE] Catalog screens: asset list, search and asset pages | M | #102, #104, #99 |
| #106 | [TASK] M2 acceptance evidence | S | #103, #105 |

**Acceptance evidence** (book 9.12; issue #106):

- An end-to-end test registers versions of CSV (with a dialect), JSON, JSONL and Parquet assets, finds them by search and deletes one through purge
- The catalog search measurement is recorded
- Documentation of the catalog and formats is updated

## M3 — Unified Ingestion and Data Quality

| Issue | Title | Size | Depends on |
|---|---|---|---|
| #107 | [FEATURE] Durable jobs with retries, timeouts, cancellation and recovery | L | #100 |
| #108 | [FEATURE] Unified file ingestion through the connector contract | L | #100, #106, #107, #102 |
| #109 | [FEATURE] Quality rules, quality reports and basic profiling | M | #108 |
| #110 | [FEATURE] Live progress and confirmed review actions | M | #108, #98, #107 |
| #111 | [FEATURE] Ingestion screens: upload, progress, quality report and review | M | #109, #110 |
| #112 | [TASK] M3 acceptance evidence and v2 large-file run | S | #109, #111, #108 |

**Acceptance evidence** (book 9.12; issue #112):

- Peak heap within the specification 08 budget
- Results recorded in the large-file run document
- End-to-end ingestion of CSV, JSON, JSONL and Parquet with quality reports
- Failure-injection results recorded
- Ingestion budgets of specification 08 measured

## M4 — Pipelines and Batch Execution

| Issue | Title | Size | Depends on |
|---|---|---|---|
| #113 | [FEATURE] Pipeline definitions: YAML and JSON parsing, validation and graph | L | #112 |
| #114 | [FEATURE] Pipeline runs: planning, native transformations, quality and write nodes | L | #113, #108 |
| #115 | [FEATURE] SQL nodes on embedded DuckDB without external access | M | #114, #103 |
| #116 | [FEATURE] Schedules for one-time and recurring runs | M | #114 |
| #117 | [FEATURE] Pipeline screens: list, definition, read-only graph and runs | M | #114, #116 |
| #118 | [TASK] M4 acceptance evidence and pipeline budgets | S | #114, #117 |

**Acceptance evidence** (book 9.12; issue #118):

- Method and raw results recorded so the run can be repeated
- A scheduled SQL pipeline runs on an ingested asset and registers its output
- Recovery after a restart mid-run is demonstrated

## M5 — Lineage, Delivery and Audit

| Issue | Title | Size | Depends on |
|---|---|---|---|
| #119 | [FEATURE] Lineage API and lineage graph screen | M | #118 |
| #120 | [FEATURE] File export and download with integrity information | M | #118 |
| #121 | [FEATURE] Audit log for authentication, membership, deletion, pipeline and export events | M | #118 |
| #122 | [FEATURE] Overview projection and overview page | M | #118 |
| #123 | [TASK] M5 acceptance evidence | S | #119, #122, #120 |

**Acceptance evidence** (book 9.12; issue #123):

- An output is followed back to its source
- Export and audit entries are demonstrated

## M6 — Hardening, Migration and v2.0.0

| Issue | Title | Size | Depends on |
|---|---|---|---|
| #124 | [FEATURE] V1 data migration, verification and rehearsal | L | #123 |
| #125 | [TASK] Retire /api/v1 and add the changed-object error | S | #124, #123 |
| #126 | [FEATURE] Docker Compose package with TLS, container images and v2 backups | L | #123, #124 |
| #127 | [TASK] Release verification: browser end-to-end tests, security review, drills and performance run | L | #123, #126, #125 |
| #128 | [DOCS] Dependency upkeep, UX and accessibility review, and v2 documentation | M | #123, #125, #124 |
| #129 | [TASK] v2.0.0 release checklist and acceptance evidence | S | #125, #126, #127, #128 |

**Acceptance evidence** (book 9.12; issue #129):

- Every release requirement has evidence
- Version and changelog set together

## Coverage of the book's scope

Every scope item of book sections 9.4 to 9.9 is covered by the issue of its milestone whose title names it; the user interface items of each milestone are in its screens issue, and the cross-cutting work of section 9.11 (tests, documentation, security, performance, accessibility) is part of every issue's acceptance criteria and of each milestone's acceptance evidence issue.
