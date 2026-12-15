# V2 domain contracts and database ownership

- Status: Accepted for implementation (V2 M0)
- Issue: #85
- Book references: sections 3.4, 3.7, 3.9, 3.10, 7.8
- Builds on: [01 Module map](01-module-map.md), [ADR-0001](../../adr/0001-persistence-with-jdbcclient-and-flyway.md)

This document fixes what each v2 domain exposes to the others, which events it publishes, and which tables it owns. It is the rule set behind the module map: modules stay decoupled only if they also stay out of each other's tables.

## 1. Rules that apply to every domain

### 1.1 Table ownership

1. **Every table has exactly one owning domain.** Only the owning module's `infrastructure.persistence` package writes or reads it with SQL.
2. **Table names carry the owner's prefix**: `identity_`, `catalog_`, `formats_`, `quality_`, `ingestion_`, `pipelines_`, `execution_`, `storage_`, `lineage_`, `governance_`, `delivery_`, `observability_`. The one shared table, the transactional outbox, uses `platform_` and is owned by `kernel` (section 3). The prefix makes ownership visible in every SQL statement and lets the architecture test of document 01 check it.
3. **One database, one schema.** All tables stay in one PostgreSQL schema, as in V1, so that `TemporarySchema` keeps working for tests and Flyway keeps one ordered history. Prefixes, not PostgreSQL schemas, mark ownership.
4. **Migrations live with their owner.** Each module keeps its migrations in `src/main/resources/db/migration/<module>/`, and Flyway scans `classpath:db/migration` recursively. Versions form one global sequence (`V4__catalog_assets.sql`, `V5__ingestion_requests.sql`, ...); a duplicate version fails Flyway validation at startup and in tests. ADR-0001 still applies: never edit a merged migration, `JdbcClient` only, JPA and jOOQ banned.
5. **Cross-domain foreign keys are integrity constraints, never a read path.** A table may reference another domain's primary key only when those rows are never physically deleted (workspaces, accounts, assets, asset versions, jobs). Reading the referenced data still goes through the owner's query contract.

### 1.2 Cross-domain reads

A module that needs another domain's data uses one of three mechanisms, chosen in this order:

| Mechanism | When | Example |
|---|---|---|
| **Query service** (direct call to the owner's `api`) | An immediate, consistent answer is needed | Ingestion asks `CatalogQueries.findAsset` before registering a version |
| **Projection** (the reader keeps its own table, fed by the owner's events) | Many reads, aggregates, tolerance for a short delay | The overview page counts assets and failed jobs from events |
| **Port implemented by the other domain** (`kernel` interface, wired by the assembly) | A lower module must ask a higher one, which may not be imported | The catalog asks `DeletionGuard`s whether a version is still used |

Section 4 lists every cross-domain read with the mechanism it uses. A read not listed there needs this document updated first.

### 1.3 Storage references, never paths

Any contract that names stored bytes uses `StorageReference(provider, objectKey)` from `storage-api`. No contract, event payload, API response or log line carries an absolute filesystem path, and the user's filename is never part of an object key. Only `storage-local` turns a key into a path (V1 invariant, kept).

### 1.4 Workspace context in every workspace contract

Every command and query that touches a workspace resource takes a `WorkspaceContext` (from `kernel`): the workspace ID, the acting principal (account ID or `SYSTEM` for scheduled and recovery work), and the request's correlation ID. The first thing each application service does is call `AccessControl.require(context, permission, resource)`. A query never returns rows from another workspace: every repository query filters on `workspace_id` and the tests of each domain include a cross-workspace case. Resources that are not inside a workspace are few and named: accounts, sessions, workspaces themselves, the classification policy revisions, the outbox.

### 1.5 Transactions

The V1 rule stays: **no database transaction is held across file I/O, DuckDB work or network calls.** Every command that does external work follows the three-region pattern of V1:

1. **Claim** in a short transaction: a conditional, fenced update that must change exactly one row (state, attempt, run owner).
2. **External work** outside any transaction: streaming bytes, validating, copying, running SQL in DuckDB.
3. **Finalize** in a short transaction that commits all related facts atomically: the domain record, the job transition, the job event, the outbox entry, any cleanup task, and any lineage or audit row the operation requires.

Commands without external work run in one short transaction that includes their outbox entry. The tables in section 2 state the boundary for each command.

### 1.6 Events

A domain event is a past-tense fact (`catalog.asset-version.registered`). It is written to the outbox in the same transaction as the change it describes, and published to in-process listeners and the WebSocket after commit (document 05 defines naming, envelope and delivery). Events are notifications: no domain may treat an event as the only record of a fact, and every event can be re-derived from the owner's tables.

## 2. Contracts per domain

Each entry lists the public commands and queries (names are contract names, not final Java signatures), the events published, the tables owned and the milestone that introduces them. Commands marked **3-region** follow section 1.5; the others run in one short transaction.

### 2.1 Identity (`identity`)

| Contract | Kind | Transaction |
|---|---|---|
| `AuthenticationService.login(username, password)` / `logout(session)` | Command | One short transaction (session row, login attempt row, outbox) |
| `AccountCommands.create / disable / changePassword` | Command | One short transaction |
| `WorkspaceCommands.create / rename`, `MembershipCommands.add / changeRole / remove` | Command | One short transaction |
| `AccessControl.require(context, permission, resource)` (implements the `kernel` port) | Query | Read-only |
| `WorkspaceQueries.listForAccount`, `MembershipQueries.members(workspace)` | Query | Read-only |

- **Events:** `identity.account.created`, `identity.account.disabled`, `identity.account.password-changed`, `identity.login.succeeded`, `identity.login.failed`, `identity.session.ended` (logout, account disabled or password changed; ends the account's WebSocket subscriptions), `identity.membership.added`, `identity.membership.role-changed`, `identity.membership.removed`, `identity.workspace.created`.
- **Tables:** `identity_accounts`, `identity_sessions`, `identity_login_attempts`, `identity_workspaces`, `identity_memberships` (M1).
- Roles are `ADMINISTRATOR`, `MEMBER`, `VIEWER` per workspace plus a platform-administrator flag on the account (book 6.3, M1 scope). Permissions are explicit per resource and operation (document 05 lists them); a role is a named set of permissions and never replaces a permission check.

### 2.2 Catalog (`catalog`)

| Contract | Kind | Transaction |
|---|---|---|
| `AssetCommands.register(context, name, type, description, owner)` | Command | One short transaction |
| `AssetCommands.updateMetadata / tag / untag / changeOwner` | Command | One short transaction |
| `AssetVersionCommands.register(context, assetId, VersionRegistration)` | Command | Called inside the finalize transaction of ingestion or pipelines (the caller owns the transaction) |
| `AssetVersionCommands.requestDeletion(context, versionId)` | Command | One short transaction: asks every `DeletionGuard`, marks deleted, sets `purge_after`, schedules the purge task, outbox |
| `VersionPurgeHandler` (implements the execution `TaskHandler` for task type `VERSION_PURGE`) | Handler | 3-region: claim, verified removal through `storage-api`, finalize `purged_at` and outbox |
| `CatalogQueries.findAsset / findVersion / latestVersion / search(filter, page)` | Query | Read-only |

- `VersionRegistration` carries the `StorageReference`, size, SHA-256, storage tier and classification policy revision, schema ID, format and dialect, and the source operation (job ID). It never carries a path.
- **Events:** `catalog.asset.registered`, `catalog.asset.updated`, `catalog.asset-version.registered`, `catalog.asset-version.deletion-requested`, `catalog.asset-version.purged`.
- **Tables:** `catalog_assets`, `catalog_asset_versions`, `catalog_tags`, `catalog_asset_tags` (M2).

### 2.3 Formats and schemas (`formats`)

| Contract | Kind | Transaction |
|---|---|---|
| `DataFormatProvider` (`formatId`, `supports`, `detect`, `validate`, `openReader`) for CSV, JSON, JSONL, and Parquet (implemented in `processing` on DuckDB) | SPI, pure | No database access; reads an `InputStream` given by the caller |
| `SchemaCommands.register(context, assetId, SchemaDescriptor)` | Command | Inside the caller's finalize transaction; returns an existing schema ID when the fingerprint matches |
| `SchemaQueries.find(schemaId)`, `SchemaQueries.compare(fromSchemaId, toSchemaId)` | Query | Read-only |

- Providers are given streams, never references or paths: the caller (ingestion, quality, processing) opens the object through `storage-api`.
- **Events:** `formats.schema.registered`, `formats.schema.changed` (a new version's schema differs from the previous version's).
- **Tables:** `formats_schemas`, `formats_schema_changes` (M2).

### 2.4 Quality (`quality`)

| Contract | Kind | Transaction |
|---|---|---|
| `RuleSetCommands.define(context, assetId, rules)` | Command | One short transaction; records the asset's next immutable revision (an empty list removes every rule from later evaluations) |
| `QualityEvaluator.evaluate(context, assetId, reader)` | Command | No transaction: reads the asset's current rules, then streams every record once, evaluating the rules and profiling every column in bounded memory |
| `QualityEvaluator.record(context, versionId, jobId, evaluation)` | Command | Joins the caller's finalize transaction, which also registers the version |
| `QualityQueries.currentRuleSet(assetId) / reportsForVersion / profile(versionId)` | Query | Read-only |

- **Rules (M3):** `NOT_NULL`, `UNIQUE`, `RANGE`, `PATTERN`, `ALLOWED_VALUES` per column and `ROW_COUNT`, each with severity `ERROR` or `WARNING`; at most 50 rules per set and 3 `UNIQUE` rules. A report is `FAILED` when an `ERROR` rule fails and `ERROR` when a rule cannot be evaluated (an unknown column, more than 262,144 distinct values for `UNIQUE`, or a pattern whose matching costs far more than the value's length); failing rules never fail the job. Results hold counts, metrics and at most 20 failing line numbers, never data values. `UNIQUE` keeps 64-bit hashes of the values, so memory depends on the number of distinct values, not their length.
- **Profile:** row count and, for the first 256 columns, the empty count and the minimum and maximum (numeric when every non-empty value is a number, otherwise text compared by its first 256 characters).
- **Events:** `quality.rule-set.defined`, `quality.report.recorded`, `quality.evaluation.failed` (a report that did not pass; not an operational error).
- **Tables:** `quality_rule_sets`, `quality_rules`, `quality_reports`, `quality_rule_results`, `quality_profiles` (M3).

### 2.5 Ingestion (`ingestion`)

| Contract | Kind | Transaction |
|---|---|---|
| `IngestionCommands.initialize(context, IngestionRequest)` | Command | One short transaction (request row, outbox) |
| `IngestionCommands.upload(context, requestId, stream)` | Command | 3-region: claim the attempt, stream to staging and verify size and SHA-256, finalize `STAGED` |
| `IngestionCommands.submit(context, requestId)` | Command | One short transaction: creates the ingestion job through `JobCommands.create` |
| `IngestionJobHandler` (implements `JobHandler` for kind `INGESTION`) | Handler | 3-region per step: detect and validate, evaluate quality, classify, verified transfer, finalize (asset version, schema, quality report, lineage edge, job transition, cleanup task, outbox) in one transaction |
| `IngestionQueries.find / list(context, page)` | Query | Read-only |

- **Events:** `ingestion.request.initialized`, `ingestion.upload.staged`, `ingestion.upload.recovery-required`, `ingestion.request.completed`, `ingestion.request.quarantined`, `ingestion.request.expired` (the quarantined bytes were removed after the retention window).
- **Tables:** `ingestion_requests` (M3; the quarantine object and its expiry are columns of the request, so there is no separate quarantine table; V1 `datasets` rows migrate here and into the catalog, document 07).
- **Maintenance:** `STAGING_CLEANUP` (scheduled in the finalize transaction, so it never runs before the commit) and `QUARANTINE_EXPIRY` (due at the expiry) task handlers; both remove bytes only after verifying the recorded size and SHA-256.
- **Objects (ADR-0019):** staged uploads `workspaces/<ws>/ingestion/<requestId>/uploads/<attemptId>/content`; a valid file becomes the asset version whose ID is the job attempt's key; an invalid file becomes the attempt's `quarantine` artifact.

### 2.6 Extensions (`extensions`)

| Contract | Kind | Transaction |
|---|---|---|
| `SourceConnector`, `DestinationConnector` (versioned SPI: `descriptor`, `capabilities`, `validateConfiguration`, `open`) | SPI | Connectors never touch DataOrbit tables; they return streams |
| `ConnectorRegistry.list / find(connectorId)` | Query | In memory; built-in connectors are registered at startup |

- **Events:** none in v2.
- **Tables:** none in v2. Connector configuration is stored by the domain that uses it (ingestion request, export request). Secrets are referenced by name through the secret abstraction (book 6.6), never stored in these rows.

### 2.7 Pipelines (`pipelines`) and the `processing` adapter

| Contract | Kind | Transaction |
|---|---|---|
| `PipelineCommands.create / publishVersion(context, definitionText, format)` | Command | One short transaction: parse, validate against the schema (document 06), store the version with its validation result, outbox |
| `PipelineCommands.run(context, pipelineVersionId, parameters)` | Command | One short transaction: creates a job of kind `PIPELINE_RUN` |
| `PipelineJobHandler` (implements `JobHandler`) | Handler | Per node, 3-region: claim the step, run it through `TransformationEngine` outside any transaction, finalize the step (output version, lineage edges, step state, outbox) |
| `PipelineQueries.find / versions / plan / runSteps` | Query | Read-only |
| `TransformationEngine` (in `processing`) | SPI | No database access; DuckDB runs on files read and written through `storage-api` |
| `DeletionGuard` implementation | Port | Read-only: refuses deletion of a version an active pipeline version names as a pinned input |

- **Events:** `pipelines.pipeline.created`, `pipelines.version.published`, `pipelines.step.completed`, `pipelines.step.failed`.
- **Tables:** `pipelines_definitions`, `pipelines_definition_versions`, `pipelines_run_steps` (M4).

### 2.8 Execution (`execution`)

| Contract | Kind | Transaction |
|---|---|---|
| `JobCommands.create(context, kind, subjectId, options)` | Command | Inside the caller's transaction, so the job exists only if the caller's change commits |
| `JobCommands.cancel(context, jobId)` | Command | One short transaction (conditional, document 04) |
| `JobCommands.retry(context, jobId)` | Command | One short transaction (only from states that allow it, document 04) |
| `ScheduleCommands.create / pause / resume / delete` | Command | One short transaction |
| `JobHandler` (SPI implemented by ingestion, pipelines and delivery) | Port | The executor calls it outside any transaction; the handler claims and finalizes with the fenced `JobTransitions` API |
| `JobTransitions.claim / advance / succeed / fail / requireRecovery` | Command | Called by handlers inside their own short transactions; every call is fenced on job, attempt and run owner and must change exactly one row |
| `JobQueries.find / list / attempts / events(context, ...)` | Query | Read-only |
| `TaskCommands.schedule(type, subjectId, target, expectedSha256, dueAt)` and `TaskHandler` (SPI) | Command, port | `schedule` runs inside the caller's transaction. Execution claims due tasks and calls the handler of the owning domain (ingestion: `STAGING_CLEANUP`, `QUARANTINE_EXPIRY`; catalog: `VERSION_PURGE`); the handler follows the 3-region pattern, as V1 maintenance did |

- Runtime ownership (ADR-0002 advisory lock) moves here: the application run ID fences every claim.
- **Events:** `execution.job.created`, `execution.job.started`, `execution.job.progressed` (WebSocket only, not stored, document 05), `execution.job.retry-scheduled`, `execution.job.succeeded`, `execution.job.failed`, `execution.job.cancelled`, `execution.job.recovery-required`, `execution.job.review-retried`, `execution.task.blocked`.
- **Tables:** `execution_jobs`, `execution_job_attempts`, `execution_job_events`, `execution_schedules`, `execution_maintenance_tasks` (M2 for maintenance tasks, M3 for jobs, M4 for schedules; V1 `processing_jobs`, `processing_events` and `maintenance_tasks` migrate here).

### 2.9 Storage (`storage-api`, `storage-local`, `classification`)

| Contract | Kind | Transaction |
|---|---|---|
| `StorageService` operations (stage, open, verified transfer, quarantine, verified removal, inspect, and the M2 additions for asset versions and artifacts) | SPI | No database access, ever |
| `DatasetClassifier.classify(size)` with an injected `ClassificationPolicy` | Pure | None |
| `ClassificationPolicyRevisions.current / find(revision)` | Query | Read-only; revisions are immutable rows |

- **Events:** none; storage outcomes are reported by the domain that called storage.
- **Tables:** `storage_classification_policies`: the V1 `classification_policies` table, read under its V1 name from M2 and renamed by the M6 migration (document 07); rows unchanged and still immutable.

### 2.10 Lineage (`lineage`)

| Contract | Kind | Transaction |
|---|---|---|
| `LineageRecorder.record(context, edges)` | Command | Inside the caller's finalize transaction, so a version and its lineage commit together |
| `LineageQueries.upstream / downstream(context, versionId, depth)`, `provenance(versionId)` | Query | Read-only |
| `DeletionGuard` implementation | Port | Refuses deletion of a version that has downstream versions which are not deleted |

- **Events:** `lineage.edges.recorded`.
- **Tables:** `lineage_edges` (M5; ingestion and pipelines record edges from the first version they create in M3 and M4, so the table is introduced in M3 and its query API in M5).

### 2.11 Governance (`governance`)

| Contract | Kind | Transaction |
|---|---|---|
| Audit recorder (outbox listener for the audited event types) | Projection | One short transaction per batch of events; idempotent on event ID |
| `AuditQueries.list(context, filter, page)`, `listPlatform(reader, filter, page)` | Query | Read-only; a workspace's records for its administrators (`audit.read`), the platform records (no workspace) for platform administrators, asked through the `PlatformAdministrators` port |

- **Events:** none.
- **Tables:** `governance_audit_log` (M5; append-only, protected by a trigger like V1 `processing_events`). Ownership lives on the catalog asset; the deletion retention window is a catalog setting in v2. Retention policies per category are v3.

### 2.12 Delivery (`delivery`)

| Contract | Kind | Transaction |
|---|---|---|
| `ExportCommands.request(context, versionId, destination)` | Command | One short transaction: export row and job of kind `EXPORT` |
| `ExportJobHandler` (implements `JobHandler`) | Handler | 3-region: claim, write through the destination connector with integrity check, finalize |
| `DownloadService.open(context, versionId)` | Query | Read-only claim of eligibility, then streaming outside any transaction |
| `DeliveryQueries.list(context, page)` | Query | Read-only |

- **Events:** `delivery.export.completed`, `delivery.export.failed`, `delivery.download.served`.
- **Tables:** `delivery_exports` (M5).

### 2.13 Observability (`observability`)

| Contract | Kind | Transaction |
|---|---|---|
| Overview projector (outbox listener) | Projection | One short transaction per batch; idempotent on event ID |
| `OverviewQueries.overview(context)` | Query | Read-only |
| Health contributors and metrics | Runtime | None |

- **Tables:** `observability_overview_counters` and `observability_overview_events` (M5). The projector records each counted event's counter changes once in `observability_overview_events` and adds them to the daily counters in the same transaction; the counters are rebuilt from those changes at every start (`OverviewProjection.rebuild`), so emptying them loses nothing. Recent ingestions and failed jobs on the overview page are read from their own list queries.

## 3. The outbox (`kernel`)

`kernel` owns two `platform_` tables: `platform_outbox` and `platform_idempotency_keys` (the latter written only by the web layer through a `kernel` contract, document 05). `platform_outbox` is the only table written by more than one module. Each domain inserts its events through the `kernel` `DomainEventPublisher`, which takes part in the caller's transaction. Only the outbox relay in `kernel` reads it. Rows hold the event envelope of document 05, never raw data content, paths or secrets. The relay marks rows published after every in-process listener has handled them; listeners must be idempotent on the event ID because a crash between handling and marking repeats delivery.

## 4. Cross-domain reads

| Reader | Needs | From | Mechanism |
|---|---|---|---|
| Every domain | Whether the caller may act | Identity | `AccessControl` port (in `kernel`, implemented by `identity`) |
| Ingestion | Target asset exists, latest version, schema of latest version | Catalog, Formats | Query service (`CatalogQueries`, `SchemaQueries`) |
| Ingestion | Registering the version, schema, report, lineage | Catalog, Formats, Quality, Lineage | Command contracts inside ingestion's finalize transaction |
| Ingestion | Tier for a size | Storage | `DatasetClassifier` (pure) and `ClassificationPolicyRevisions` |
| Pipelines | Input versions and their storage references | Catalog | Query service (`CatalogQueries.findVersion`) |
| Pipelines | Quality checks as pipeline nodes | Quality | `QualityEvaluator` |
| Delivery | Version's storage reference, checksum, eligibility | Catalog | Query service |
| Catalog | Whether a version may be deleted | Lineage, Pipelines | `DeletionGuard` port |
| Execution | What a job or maintenance task does | Ingestion, Pipelines, Delivery, Catalog | `JobHandler` and `TaskHandler` ports |
| Governance | Audited actions | All | Projection from events |
| Observability | Counts for the overview | Catalog, Ingestion, Execution, Quality, Storage usage | Projection from events |
| Web | Everything it shows | All | Query services of each domain; never SQL |

## 5. Verification

- The architecture test (document 01, section 6) fails on SQL that names a table outside the module's prefix.
- Each module's repository tests run against `TemporarySchema` and include a cross-workspace read that must return nothing.
- Contract tests (book 8.5) cover the pairs in section 4 as each milestone introduces them.
