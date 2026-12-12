# DataOrbit v2 design specifications

These documents are the output of V2 Milestone 0 (Product and Technical Foundations, book section 9.3). They turn the [v2 engineering book](../../book/v2/DataOrbit-v2-Engineering-Book.md) into implementation-ready specifications for milestones M1 to M6.

The book stays the approved planning baseline. Where a specification here makes a choice the book leaves open, the specification is the reference for implementation; where it would change an approved direction, an ADR in [`docs/adr/`](../../adr/) records the change. None of these documents claims that a capability is implemented: each one names the milestone that builds what it describes.

| No. | Specification | Issue |
|---|---|---|
| 01 | [Module map and domain boundaries](01-module-map.md) | #84 |
| 02 | [Domain contracts and database ownership](02-contracts-and-ownership.md) | #85 |
| 03 | [Data model](03-data-model.md) | #86 |
| 04 | [Unified job state model and V1 job states](04-job-state-model.md) | #87 |
| 05 | [API, error, event and WebSocket conventions](05-api-conventions.md) | #88 |
| 06 | [Pipeline definition schema for YAML and JSON](06-pipeline-definition.md) | #89 |
| 07 | [V1 to V2 migration strategy](07-v1-migration.md) | #90 |
| 08 | [Performance budgets from measured V1 workloads](08-performance-budgets.md) | #91 |
| 09 | [UI design system principles and page inventory](09-ui-principles-and-pages.md) | #93 |

The decisions behind these specifications are recorded as [ADR-0007 to ADR-0017](../../adr/README.md) (#92). The implementation backlog for M1 to M6 is in [`docs/planning/v2-backlog.md`](../../planning/v2-backlog.md) (#93).
