# V2 module map and domain boundaries

- Status: Accepted for implementation (V2 M0)
- Issue: #84
- Book references: sections 3.1 to 3.5, 4.1 to 4.14, 9.3
- Related: [02 Domain contracts and database ownership](02-contracts-and-ownership.md), [ADR-0017](../../adr/0017-v2-module-layout-and-table-ownership.md)

This document turns the domain design of the v2 engineering book into the physical Maven modules of the v2 backend. It fixes which module owns each domain, what each module exposes, and which other DataOrbit modules it may depend on. M1 creates the modules and the build enforces the dependency rules from the first commit, as V1 did for its nine modules.

## 1. Principles

1. **One owner per domain.** Every domain in the book's responsibility matrix (section 4.14) is owned by exactly one module. A module may hold supporting code for its domain (an adapter, a pure policy), but no domain is split across two modules.
2. **Acyclic dependencies, enforced by the build.** Each module's `pom.xml` lists its allowed DataOrbit dependencies in the `enforce-module-direction` Maven Enforcer rule (`bannedDependencies`: exclude `${project.groupId}:*`, include the allowed modules). Adding a dependency means changing that allow-list in the same pull request and in this document.
3. **Dependency inversion instead of back-references.** When a lower module needs something from a higher one (execution running an ingestion step, the catalog asking whether a version is still in use), the lower module defines a small interface and the higher module implements it. The application assembly wires the implementations together. This keeps the graph acyclic without shared tables or events where a direct answer is needed.
4. **Only `api` packages cross module boundaries.** Each domain module has the package layout of book section 3.4: `api` (contracts and service interfaces, the only package other modules may import), `application`, `domain` and `infrastructure`. A build-time architecture test (section 6) fails if another module imports anything outside `api`.
5. **The assembly holds no business logic.** `dataorbit-app` contains the Spring Boot entry point, configuration of beans, and nothing that decides anything about data, jobs or access.
6. **Infrastructure stays at the edge.** Filesystem access lives only in `storage-local`, except for DuckDB's scratch files, which `processing` keeps in its own work directory (spooled inputs and spill files, deleted after each use, never object keys); DuckDB only in `processing`; HTTP and WebSocket only in `web`. Each domain module holds its own JDBC persistence adapter in its `infrastructure` package (V1 kept all JDBC adapters in `dataorbit-app`; v2 moves them to their owners, see document 02).

## 2. The v2 modules

Twenty Maven modules: six are kept from V1, fourteen are new, and three V1 modules (`validation`, `status`, `workflow`) are replaced by them.

| Module | Kind | Owns (domain, book section) | Public contracts (`api` package) |
|---|---|---|---|
| `kernel` | Shared foundation | No domain. Shared value types only | Typed identifiers (`WorkspaceId`, `AccountId`, `AssetId`, `AssetVersionId`, `JobId`, `RunId`, `PipelineId`, ...), `WorkspaceContext`, `Page`/`PageRequest`, `ApplicationRunId`, domain event envelope and `DomainEventPublisher`, outbox contract, `AccessControl` port, `DeletionGuard` port, stable error-code base types, `Clock` access |
| `configuration` | Shared foundation | No domain. Central settings loading | Startup-setting validation helpers (`RequiredSetting`, `NumericSetting`, `LoopbackBindAddress`), `InvalidStartupSettingException`, the platform settings record. Domain settings records live in their domain modules (section 4) |
| `identity` | Domain | Identity and tenancy (4.2) | Accounts, sessions, workspaces, membership, roles; `AccessControl` implementation; authentication service used by `web` |
| `catalog` | Domain | Catalog and asset management (4.3) | Asset and asset-version commands and queries, tags, owners, metadata search, version deletion with retention window; until M3, also the direct version upload that checks content through `formats` |
| `formats` | Domain | Formats and schemas (4.5) | `DataFormatProvider` contract and the CSV (V1 validator with dialects), JSON and JSONL providers; schema detection, registration, versioning and change detection. The Parquet provider implements this contract in `processing`, because it reads through DuckDB |
| `quality` | Domain | Data quality (4.6) | Rule definitions, rule evaluation, quality reports, basic profiling |
| `ingestion` | Domain | Ingestion (4.4) | Upload initialization and content, ingestion requests, staging coordination, the built-in file-upload connector, the ingestion job handler |
| `extensions` | Domain | Connectors and extensions (4.13) | `SourceConnector` and `DestinationConnector` contracts, connector registry and capability discovery for built-in connectors |
| `pipelines` | Domain | Pipelines (4.7) | Pipeline definitions and versions, YAML and JSON parsing against one schema, validation, execution planning, the pipeline job handler |
| `processing` | Adapter for `pipelines` | No domain (transformation engine) | Native transformations and SQL on embedded DuckDB behind a `TransformationEngine` contract; the Parquet `DataFormatProvider` (introduced in M2) |
| `execution` | Domain | Execution and jobs (4.8) | Job creation, scheduling, dispatch to the embedded executor, state transitions, retries, timeouts, cancellation, recovery, maintenance tasks; `JobHandler` and `TaskHandler` ports implemented by higher modules |
| `storage-api` | Domain contracts | Storage (4.9) | `StorageReference`, `StorageTier`, storage provider operations, integrity evidence |
| `storage-local` | Adapter for `storage-api` | Storage (4.9), local filesystem provider | None beyond `storage-api` (implements it) |
| `classification` | Pure policy for `storage-api` | Storage (4.9), tier choice | `DatasetClassifier`, `ClassificationPolicy` (unchanged V1 rules) |
| `lineage` | Domain | Lineage and provenance (4.10) | Lineage recording command, lineage graph queries, run provenance; a `DeletionGuard` implementation |
| `governance` | Domain | Governance (4.11) | Audit log (append-only) and audit queries, ownership and retention-policy settings |
| `delivery` | Domain | Export and delivery (5.15) | Export requests, file export and download with integrity information, delivery history |
| `observability` | Domain | Observability and analytics (4.12) | Structured logging setup, metrics, health contributors, overview projection and its query |
| `web` | Interface adapter | No domain (REST, WebSocket, OpenAPI) | None: controllers, error mapping, WebSocket endpoint, security filter chain, OpenAPI generation |
| `dataorbit-app` | Assembly | No domain | None: entry point and bean wiring only |

`storage-api`, `storage-local` and `classification` together form the Storage domain. The domain is owned by `storage-api` (its contracts); `storage-local` and `classification` are an adapter and a pure policy that the domain uses, so the domain is still defined in exactly one place. `processing` is to `pipelines` what `storage-local` is to `storage-api`: it isolates the DuckDB dependency so no other module can reach it.

Delivery is not a row of the book's matrix in section 4.14, but section 5.15 and milestone M5 define it as a capability with its own records. It gets its own module so that export does not become part of the catalog or storage contracts.

### Domain-to-module check

| Domain (book 4.14) | Owning module |
|---|---|
| Identity | `identity` |
| Catalog | `catalog` |
| Ingestion | `ingestion` |
| Formats | `formats` |
| Quality | `quality` |
| Pipelines | `pipelines` |
| Execution | `execution` |
| Storage | `storage-api` |
| Lineage | `lineage` |
| Governance | `governance` |
| Observability | `observability` |
| Extensions | `extensions` |

Each domain has exactly one owner; no module owns two domains.

## 3. Dependency graph

Arrows point from a module to a module it may depend on. `dataorbit-app` depends on every module and is left out to keep the diagram readable. The graph has no cycles: the modules are listed below in a valid build order.

```mermaid
flowchart TB
    web[web]
    ingestion[ingestion]
    pipelines[pipelines]
    delivery[delivery]
    processing[processing]
    quality[quality]
    formats[formats]
    catalog[catalog]
    identity[identity]
    lineage[lineage]
    governance[governance]
    observability[observability]
    execution[execution]
    extensions[extensions]
    classification[classification]
    storagelocal[storage-local]
    storageapi[storage-api]
    configuration[configuration]
    kernel[kernel]

    web --> ingestion & pipelines & delivery & catalog & formats & quality & identity & lineage & governance & observability & execution & extensions
    ingestion --> catalog & formats & quality & execution & extensions & lineage & classification & storageapi
    pipelines --> catalog & processing & quality & execution & lineage & storageapi
    delivery --> catalog & execution & storageapi
    processing --> formats & storageapi
    quality --> formats
    formats --> storageapi
    catalog --> storageapi & execution & formats
    extensions --> storageapi
    classification --> storageapi
    storagelocal --> storageapi
    identity --> configuration

    ingestion & pipelines & delivery & processing & quality & formats & catalog & identity & lineage & governance & observability & execution & extensions & web --> kernel
```

*Figure 1. Allowed DataOrbit dependencies between v2 modules (`dataorbit-app` omitted).*

Build order (each module only depends on modules above it): `kernel`, `configuration`, `storage-api`, `storage-local`, `classification`, `identity`, `execution`, `formats`, `catalog`, `quality`, `extensions`, `lineage`, `governance`, `observability`, `processing`, `ingestion`, `pipelines`, `delivery`, `web`, `dataorbit-app`.

### Why some arrows are missing

- **`execution` depends only on `kernel`.** It knows jobs, not what a job does. Ingestion, pipelines and delivery register `JobHandler` implementations for their job kinds, and the domains that own maintenance work (ingestion, catalog) register `TaskHandler` implementations; the assembly gives the handlers to the executor. Execution can therefore run any job kind without importing any of them, and a future worker process needs only `execution` plus the handlers it runs (book section 3.5).
- **`catalog` does not depend on `lineage` or `pipelines`.** Deleting a version must be refused while a pipeline or a newer lineage relationship depends on it (book section 5.12). The catalog asks every registered `DeletionGuard` (a `kernel` port); `lineage` and `pipelines` implement it. A direct dependency would create the cycle `catalog` → `lineage` → `catalog`.
- **`lineage`, `governance` and `observability` depend only on `kernel`.** They refer to assets, versions, runs and accounts through the typed identifiers in `kernel`, not through other domains' classes. Lineage is written by direct calls from ingestion and pipelines in the same transaction as the version they register; the audit log and the overview projection are fed from domain events through the outbox (document 05).
- **Authorization is a `kernel` port.** Every domain checks permissions through `AccessControl` with the caller's `WorkspaceContext`. `identity` implements it. Domains therefore do not depend on `identity`, and no domain implements its own authentication (book section 6.2).
- **`storage-local` and `processing` are reached only through contracts.** No module other than `dataorbit-app` may depend on `storage-local`; only `pipelines` may depend on `processing`.

## 4. Allow-lists for the Maven Enforcer rule

Each row gives the `<includes>` list of the module's `enforce-module-direction` rule. Every module also excludes `${project.groupId}:*` first, as in V1. The rule checks transitive dependencies too, so the `<includes>` list holds both columns: the modules a module may use directly, and the modules those depend on (the third column). A module should still only import, through their `api` packages, the modules of the second column. External libraries are not part of this rule; they follow the dependency rules of the book and the ADRs.

| Module | Allowed DataOrbit dependencies | Also included (dependencies of allowed modules) |
|---|---|---|
| `kernel` | none | none |
| `configuration` | none | none |
| `storage-api` | none | none |
| `storage-local` | `storage-api` | none |
| `classification` | `storage-api` | none |
| `identity` | `kernel`, `configuration` | none |
| `catalog` | `kernel`, `storage-api`, `execution`, `formats` | `validation` |
| `formats` | `kernel`, `storage-api` (the V1 `validation` code merged in M6; see section 5) | none |
| `quality` | `kernel`, `formats` | `storage-api` |
| `execution` | `kernel` | none |
| `extensions` | `kernel`, `storage-api` | none |
| `lineage` | `kernel` | none |
| `governance` | `kernel` | none |
| `observability` | `kernel` | none |
| `processing` | `kernel`, `formats`, `storage-api` | none |
| `ingestion` | `kernel`, `storage-api`, `classification`, `catalog`, `formats`, `quality`, `execution`, `extensions`, `lineage` | none |
| `pipelines` | `kernel`, `storage-api`, `catalog`, `quality`, `execution`, `lineage`, `processing` | `formats` |
| `delivery` | `kernel`, `storage-api`, `catalog`, `execution` | `formats`, `validation` |
| `web` | `kernel`, `identity`, `catalog`, `formats`, `quality`, `ingestion`, `extensions`, `pipelines`, `execution`, `lineage`, `governance`, `delivery`, `observability` | `configuration`, `storage-api`, `classification`, `processing` |
| `dataorbit-app` | all modules | n/a |

`catalog` depends on `formats` so that a version uploaded directly to an asset (M2, #104) is checked and its schema registered in the same request. `formats` does not depend on `catalog`: it knows asset and version IDs only as values, and its tables reference the catalog's version rows by foreign key, which the catalog's migration adds after both tables exist. M3 ingestion builds on the same `formats` commands.

The v2 ingestion contracts (M3) live in the `api` package of `ingestion`. The V1 upload service, which stayed in the module's root package with an optional dependency on `status`, was removed in M6 with `/api/v1`.

Example for `quality`:

```xml
<bannedDependencies>
    <excludes>
        <exclude>${project.groupId}:*</exclude>
    </excludes>
    <includes>
        <include>${project.groupId}:kernel</include>
        <include>${project.groupId}:storage-api</include>
        <include>${project.groupId}:formats</include>
    </includes>
</bannedDependencies>
```

Domain modules that need settings define their own settings record (for example `CatalogSettings` with the deletion retention window) in their `api` or `application` package and validate it with the helpers from `configuration`. Only `identity` needs `configuration` as a compile dependency in the list above because it owns security settings that must fail startup when unsafe; other modules can add `configuration` when they first define settings, by changing their allow-list and this table together.

## 5. Where the V1 modules go

| V1 module | v2 destination | What happens |
|---|---|---|
| `configuration` | `configuration` (kept) | Keeps central loading and the setting helpers. Domain-specific settings (`UploadProperties`, `CsvValidationProperties`, `ClassificationProperties`, `StorageProperties`) move to their owning modules. Classification policy revisions move to the Storage domain's persistence (document 02). |
| `storage-api` | `storage-api` (kept, extended) | `StorageReference` and `StorageTier` are unchanged. The operation set grows for asset versions, artifacts and verified deletion; this revises the V1 "seven approved operations" boundary and is recorded by [ADR-0018](../../adr/0018-storage-contract-v2.md) (ten operations). |
| `storage-local` | `storage-local` (kept) | Same safe-path, no-traversal, no-symlink-escape and checksum-verified copy rules. New object keys gain a workspace prefix; V1 objects keep their keys (document 07). |
| `classification` | `classification` (kept) | Unchanged pure tier policy. Now used by `ingestion` (V1: `workflow`). |
| `validation` | `formats` (merged) | The strict streaming CSV validator becomes the core of the CSV format provider; the conformance fixtures and the bounded-memory test move with it unchanged. Dialects are added in M2. Until the V1 `workflow` that also uses it is retired in M6, the validator stays in `validation`, which `formats` depends on: the CSV provider calls its stream entry point with the declared dialect, and V1 keeps the strict comma dialect. In M6 the code, fixtures and tests move into `formats` and `validation` is removed. |
| `status` | split: `kernel`, `catalog`, `ingestion`, `execution` | `Page`, `PageRequest`, `ApplicationRunId` go to `kernel`. Dataset records and dispositions go to `catalog` (asset versions) and `ingestion` (upload state). Jobs, job events and maintenance tasks go to `execution`. |
| `ingestion` | `ingestion` (kept, rewritten) | Three-phase upload and attempt-attributed staging stay; the upload becomes the built-in file connector of the connector contract and ends by registering an asset version. |
| `workflow` | `execution` and `ingestion` (replaced) | Job claiming, state transitions, retry, startup reconciliation and the maintenance service go to `execution`. The validate, classify and store steps become the ingestion job handler in `ingestion`. |
| `dataorbit-app` | `dataorbit-app` (kept, slimmed), `web`, domain modules | Controllers, the error handler and CORS move to `web`. The `Jdbc*` adapters move to the modules that own their tables. Runtime ownership (ADR-0002) moves to `execution` (it fences job claims). Flyway configuration stays; migrations move to their owners (document 02). |

Every one of the nine V1 modules has a destination; none is dropped without a successor. M6 completed the moves: `status` and `workflow` were removed with `/api/v1` (their v2 successors had replaced them since M3), and the `validation` code, fixtures and tests now live in `formats` (`formats.infrastructure.validation`).

## 6. How the boundaries are checked

| Check | Where | Introduced |
|---|---|---|
| Module allow-lists (`enforce-module-direction`) | Each module's `pom.xml`, run by `mvn verify` | M1, first commit of each module |
| Only `api` packages are imported across modules | An architecture test in `dataorbit-app` that reads compiled classes and fails on any cross-module import outside `api` | M1. A test-scope library for this (for example ArchUnit) is proposed in M1 before it is added |
| Each module's SQL touches only its own tables | The same test scans repository SQL for table-name prefixes (document 02) | M1 |
| `dataorbit-app` holds no business logic | The architecture test allows only `@SpringBootApplication`, `@Configuration` classes and bean factories there | M1 |
| Storage API boundary | `StorageApiBoundaryTest` (kept from V1, updated by the M2 ADR) | Kept |

## 7. Open points for later milestones

- A future worker process (book section 3.5) would be a second assembly module with `execution`, the handlers it runs and their dependencies. No module needs to change for that; nothing in v2 builds it.
- The SDK, CLI and plugin modules arrive in v3 and depend only on the public API, not on these modules.
