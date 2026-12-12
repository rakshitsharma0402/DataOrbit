# Changelog

All notable changes to DataOrbit are recorded here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses [Semantic Versioning](https://semver.org/).

## [Unreleased]

### Added

- DataOrbit v2 Engineering Book (revision 2) in `docs/book/v2/`: v2 core-platform scope, architecture, milestones M0 to M6 and the planned v3 roadmap.
- V2 Milestone 0 specifications in `docs/design/v2/`: module map, domain contracts and table ownership, data model, unified job state model, API, error, event and WebSocket conventions, pipeline definition schema for YAML and JSON, V1 migration strategy, and performance budgets measured on V1 (#84 to #91).
- ADR-0007 to ADR-0016 for the v2 decisions of the book's Appendix A, entries 67 to 76, and ADR-0017 for the v2 module layout (#92).
- V2 module skeleton (#96): the fourteen new v2 modules of specification 01 beside the V1 modules, each with its `enforce-module-direction` allow-list; `kernel` contracts (typed identifiers, `WorkspaceContext`, paging, `AccessControl` and `DeletionGuard` ports, error-code base types); `ArchitectureTest`, which fails on a cross-module reference outside an `api` package, on SQL or migrations naming another domain's tables, and on non-configuration classes added to `dataorbit-app`. The development version is now `2.0.0-SNAPSHOT`.
- Correlation IDs (#96): every request gets an ID (a client may send its own canonical UUID in `X-Correlation-Id`), returned in that header and written on every log line of the request. `LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs` switches to JSON log lines.
- Accounts, sessions, workspaces and roles (#97): local accounts with PBKDF2-HMAC-SHA256 password hashes, first-administrator setup (`dataorbit.setup.admin-username`, `dataorbit.setup.admin-password-file`), server-side sessions in an `HttpOnly`, `SameSite=Strict` cookie (`Secure` behind TLS), CSRF tokens, login rate limiting with `Retry-After`, the default workspace, memberships with the roles administrator, member and viewer, and the permission table of specification 05 behind `AccessControl`. First `/api/v2` endpoints: `/session`, `/accounts`, `/workspaces` and members, with problem+json errors and identity events in the new transactional outbox (`platform_outbox`). Settings `dataorbit.identity.*` are validated at startup.
- Health and metrics (#96): Spring Boot Actuator exposes `/actuator/health` (with `/liveness` and `/readiness`, public, status only) and `/actuator/metrics` (platform administrators only); nothing else.
- V2 implementation backlog for M1 to M6 (issues #96 to #129), summarized in `docs/planning/v2-backlog.md`, and the v2 design system principles and page inventory (#93).

## [1.0.0] - 2026-12-05

Stable DataOrbit V1 and the first published release (ADR-0005, amended): versions 0.1.0 and 0.9.0 were built but never tagged. No code changes since 0.9.0.

**Milestone 7 (Integration Testing & V1 Hardening) complete** (closed 2026-12-05). The acceptance evidence is the V1 test report (`docs/testing/v1-test-report.md`): 761 backend and 53 frontend tests, every chapter 25 test ID and chapter 29 drill card covered, a 250 MB upload, Execute and download under a 128 MiB heap, the OPS-01 backup and restore rehearsal, and the security review with no critical finding open. Startup and restore procedures are in the README, `docs/setup.md` (checked from scratch) and `docs/operations/backup-and-restore.md`; accepted limitations are in `docs/known-limitations.md`. Issues #67–#72, pull requests #74–#80.

## 0.9.0 - 2026-12-05 (not tagged)

V1 release candidate (ADR-0005): the complete V1 feature set, with the failure-injection, maximum-size, backup and restore, and security evidence of Milestone 7. The evidence is gathered in `docs/testing/v1-test-report.md`; accepted limitations are in `docs/known-limitations.md`.

### Added

- End-to-end drill-card tests for handbook chapter 29 drills 1 and 5 to 8, and `docs/testing/verification-matrix.md`, which maps every chapter 25 test ID and chapter 29 drill to its tests (#67).
- Opt-in large-file check: `mvn -f backend/pom.xml -P large-file verify` uploads, executes and downloads a 250 MB CSV under a 128 MiB heap with exact SHA-256, and records peak heap and timings (#68). Results: `docs/testing/large-file-run.md`.
- Coordinated backup and restore (#69): `scripts/backup.sh` takes the database and the storage root as one set while holding the runtime ownership lock, `scripts/restore.sh` restores into a new database and root, and `scripts/verify-restore.sh` checks every retained object's size and SHA-256 against its row (OPS-01). Runbook and rehearsal: `docs/operations/backup-and-restore.md`.
- V1 test report (`docs/testing/v1-test-report.md`), known limitations (`docs/known-limitations.md`), and Linux and other-port notes in `docs/setup.md`, checked from scratch (#71).

### Security

- Security and log-hygiene review (#70): `SecurityEndToEndTest` checks traversal and symlink escape through the HTTP API, cross-origin writes (403, nothing changed), error bodies (no paths, stack traces, SQL or secrets) and logs (no CSV content or database password). Embedded Tomcat raised from 11.0.27 to 11.0.29 for the 2026-11-13 advisories; frontend development dependencies `cross-spawn` and `minimatch` updated for `npm audit` advisories. Report: `docs/testing/security-review.md`.

## 0.1.0 - 2026-12-05 (not tagged)

First usable development release (ADR-0005): upload, process, inspect and download a CSV file through the browser.

**Milestone 1 (Project Foundation) complete** (closed 2026-11-23, evidence re-run 2026-11-30). Clean build of the nine-module backend (66 tests) and the frontend, local startup from the README commands, Flyway baseline recorded in `flyway_schema_history`, and the frontend showing the backend version through CORS. Issues #1–#7, pull requests #8–#14. The evidence is in the GitHub milestone description.

**Milestone 2 (Storage Foundation) complete** (closed 2026-11-30). The Storage API contracts and the local adapter implement all seven storage operations with streaming, SHA-256 verification, no-overwrite finalization and authorized, idempotent cleanup. The failure-injection suite (62 tests; 318 backend tests in total) shows exact byte round trips, checksum-mismatch handling, source preservation and no path escape (STO-01 to STO-04). Issues #15–#20, pull requests #21 and #23–#27. The evidence is in the GitHub milestone description.

**Milestone 3 (CSV Validation & Classification) complete** (closed 2026-11-30). The parser experiment selected FastCSV 4.4.1 (ADR-0004). `StrictCsvFileValidator` passes the conformance suite: 62 tests named CSV-ENC-01 to CSV-DIA-10, from 55 workbook fixtures and 6 generated boundary fixtures. Valid and pathological inputs of up to 250 MB stay correct under a 64 MiB heap in every build. `ThresholdDatasetClassifier` passes every CLS-01 and CLS-02 boundary. 520 backend tests in total. Issues #28–#31, pull requests #32–#35. The evidence is in the GitHub milestone description.

**Milestone 4 (Ingestion & Persistence) complete** (closed 2026-12-01). An API-driven upload ends with the correct `datasets` row, a SHA-256 that matches the bytes, and deterministic `409` and `413` responses. Underneath:
- the five-table lifecycle schema
- exclusive runtime ownership
- validated startup settings, with immutable policy revisions (CLS-03)
- fenced upload claims (UPL-01, UPL-02)
- evidence-based recovery (UPL-03)
- one stable error envelope (API-01)

652 backend tests in total. Issues #22 and #36–#40, pull requests #41–#46. The evidence is in the GitHub milestone description.

**Milestone 5 (Workflow, Status & Recovery) complete** (closed 2026-12-05). Valid and invalid files run end to end through Execute: stored in their tier, or quarantined with a completed job. The status, job and event history is durable and paged. Crash scenarios are injected by restarting the real application:
- every interruption window, including JOB-02 recovery from a verified copy
- stale-owner fencing
- blocked review for ambiguous evidence
- controlled manual retry
- durable maintenance (MNT-01, MNT-02)

749 backend tests in total. Issues #47–#52, pull requests #53–#57. The evidence is in the GitHub milestone description.

**Milestone 6 (React Frontend) complete** (closed 2026-12-05). In a real browser against the packaged backend, a user uploads a CSV with measured transfer progress, processes it, follows its recorded steps on the pipeline diagram, reads its attempts and events, and downloads it. The download is byte-identical (SHA-256 `115ca13a…`). An invalid file is quarantined and offers no download. None of this needs a database or filesystem command. 53 frontend tests, including UI-01. Issues #58–#62, pull requests #64–#66. The evidence is in the GitHub milestone description.

### Added

- Repository documentation: README, CONTRIBUTING, architecture decision records (ADR-0001 to ADR-0005), milestone and backlog plans, issue and pull request templates, and the GitHub Engineering Standard.
- DataOrbit V1 Architecture & Engineering Handbook (first book-style edition, 10 November 2026) as a PDF, with a Markdown edition split into 31 chapters.
- MIT License.
- Development setup guide (`docs/setup.md`) with verified toolchain versions and local PostgreSQL setup.
- ADR-0006: Java 25 as the development baseline, in place of the handbook's proposed Java 21.
- Backend Maven parent project (`io.github.rakshitsharma0402:dataorbit-parent`, version `${revision}` = `0.1.0-SNAPSHOT`) with the nine approved modules. The build enforces JDK 25+, Maven 3.9+ and each module's allowed dependency direction.
- Spring Boot 4.2.0 backend entry point with `GET /api/v1/version`. Startup fails, with a short report naming the setting, unless `server.address` is a literal loopback IP and `dataorbit.frontend-origin` is a loopback http(s) origin.
- PostgreSQL connection and Flyway baseline migration (`V1__baseline.sql`), applied on startup. Startup fails, before any SQL runs, if `DATAORBIT_DB_PASSWORD` is not set; a failed migration or an unreachable database also stops startup. The build bans JPA/Hibernate and jOOQ (ADR-0001).
- Minimal React 19 + TypeScript frontend (Vite 8, Vitest) that shows the backend version, served on `127.0.0.1:5173` only. The backend allows CORS from exactly `dataorbit.frontend-origin` (now `http://127.0.0.1:5173` by default) and rejects other browser origins with 403.
- Continuous integration: GitHub Actions jobs `backend` (Maven build and tests against PostgreSQL 18.6) and `frontend` (type check, lint, tests, production build) on every pull request and push to `main`.
- README getting-started guide (build, run, check and settings), and the GitHub setup runbook updated with the applied `main` and tag rulesets.
- Storage API contracts in `storage-api` (Milestone 2): `StorageReference(provider, objectKey)`, `StorageTier`, request and result records for the seven storage operations, and the `StorageService` port. Constructors reject invalid values (unsafe object keys, malformed SHA-256, negative sizes, a staged object named as its own retained copy). `StagingRequest` carries the upload attempt ID (ADR-0003). A test fails the build if any public storage contract exposes `java.nio.file.Path` or `java.io.File`.
- Local storage adapter, staging (Milestone 2): `LocalStorageService.stage` streams an upload into `staging/{datasetId}/{attemptId}.csv.part`, counts actual bytes against the cap (cap + 1 is rejected without reading further), computes SHA-256 while writing, forces the bytes to disk and renames atomically to the final name without ever overwriting (ADR-0003). Object keys resolve beneath the storage root only, refusing symbolic links and traversal. The user's filename becomes a sanitized `safeFilename` and is never part of a key. `StorageException` reports refusals with a stable `StorageFailure` reason.
- Local storage adapter, reading (Milestone 2): `LocalStorageService.open` returns a closeable, unbuffered stream over a finalized object, with its size taken from the same open file. Read failures arrive as `StorageFailure.READ_FAILED`, so they can never be mistaken for invalid CSV. Missing objects are `OBJECT_NOT_FOUND`; temporary `.part` objects, symbolic links and other providers are refused.
- Local storage adapter, verified copies (Milestone 2): `transfer` copies a staged upload into `{hot,warm,cold}/{datasetId}/{datasetId}.csv` and `quarantine` into `quarantine/{datasetId}/{datasetId}.csv`. Each copy is written to a `.part` file, re-read from disk and checked against the recorded size and SHA-256, then renamed without overwriting; a mismatch is `StorageFailure.CHECKSUM_MISMATCH`. The staged source is never modified or removed, and only a finalized staging object of the same dataset can be copied. An identical existing destination is returned as verified, so a retry after a crash succeeds; a different one is refused and left untouched.
- Local storage adapter, cleanup and inspection (Milestone 2): `cleanupStaging` removes a staged upload only after verifying, on every call, that this dataset's retained or quarantine copy exists with the expected SHA-256, and only if the staged bytes match too; a repeated cleanup reports `ALREADY_ABSENT`. `removeQuarantinedObject` removes only this dataset's quarantine object with the authorized SHA-256. Mismatched or foreign objects are refused and kept. `inspect` reports each of a dataset's objects as `FINALIZED`, `TEMPORARY`, `MISSING` or `UNREADABLE`, with size, SHA-256 and the upload attempt parsed from staging names (`ObjectEvidence.uploadAttemptId`), and never changes anything. Every `StorageService` operation is now implemented.
- Storage failure-injection suite (Milestone 2 evidence): `StorageFailureInjectionTest` covers STO-01 to STO-04, path escape for every storage operation and file-handle leaks on failure. Every scenario compares the SHA-256 of every file in the storage tree before and after, and checks that error messages contain no local paths.
- CSV parser conformance experiment (Milestone 3, #28): a standalone project in `experiments/csv-parser-conformance/`, outside the production modules, compares FastCSV 4.4.1 and uniVocity 2.9.1. It covers 60 workbook fixtures (52 committed as raw bytes with SHA-256, the rest generated at run time), plus performance runs under a 64 MiB heap cap on 10–250 MB valid and pathological inputs. Results are in `RESULTS.md`. FastCSV passed every gate; uniVocity failed five fixtures (mixed line endings, whitespace after a closing quote).
- Validation contracts (Milestone 3, #29): `FileValidator`, `ValidationRequest`, `ValidationResult`, `ValidationIssue`, the ten `ValidationIssueCode`s with `ValidationSeverity` and `ValidationOutcome`, and the immutable `CsvValidationPolicy`. A result copies its issues and cannot be VALID with an ERROR, INVALID without one, or truncated unless INVALID. Each code has a fixed severity (NO_DATA_RECORDS is the only warning) and one fixed, safe message, so an issue can never carry CSV cell content. The policy rejects non-positive limits; its defaults are named by unit (1,000,000 UTF-16 code units per field, 4,194,304 UTF-8 source bytes per record). `FileValidator.validate` throws `IOException` for read failures, which are never reported as INVALID. No parser yet.
- Strict streaming CSV validator (Milestone 3, #30): `StrictCsvFileValidator` implements `FileValidator` on FastCSV 4.4.1 (ADR-0004). It opens the staged file through `StorageService` and closes it on every outcome; a read failure is rethrown, never reported as INVALID.
  - Strict UTF-8 with one leading BOM; malformed input is INVALID_ENCODING at the line where its record begins, also inside a multi-line quoted field.
  - Whitespace-only lines are ignored at any length and never count toward the record limit.
  - Field (UTF-16 units), record (UTF-8 source bytes) and column limits are checked as each field is tokenized; header keys, column consistency and the issue budget with error priority follow handbook chapter 08.
  - The field limit can be at most 536,866,814 UTF-16 units (FastCSV's buffer limit).
  - Conformance suite: the experiment's 52 workbook fixtures plus three new ones (ENC-G, LIN-H, LIN-I) and six generated boundary fixtures, named CSV-ENC-01 to CSV-DIA-10. Bounded-memory runs under a 64 MiB heap cover valid and pathological inputs of up to 250 MB, in every build.
- Storage-tier classification (Milestone 3, #31): `DatasetClassifier` with `ThresholdDatasetClassifier`, `ClassificationRequest`, `ClassificationResult` and the immutable `ClassificationPolicy`. Inclusive thresholds in exact decimal bytes (defaults: HOT up to 10,000,000, WARM up to 100,000,000, COLD above). The policy rejects a negative HOT maximum and a WARM maximum not above it. A result carries the request's dataset ID, the size and the policy it was decided with, and cannot contradict them. No upload cap, no I/O, no configuration access.
- Lifecycle schema (Milestone 4, #36): Flyway migration `V2__lifecycle_schema.sql` creates the five tables from handbook chapter 13: `datasets`, `processing_jobs`, `processing_events`, `classification_policies` and `maintenance_tasks`. States are `TEXT` with `CHECK` lists, instants are `TIMESTAMPTZ`, and stored objects are provider + object key. Cross-column checks reject impossible datasets (an upload claim without an owner, STAGED without its checksum, STORED without a tier). A partial unique index allows at most one active processing job per dataset, and at most one open maintenance task per dataset and type. An event's job must belong to the same dataset. Triggers make events append-only and policy revisions immutable (SQLSTATE `DOR01`).
- Exclusive runtime ownership (Milestone 4, #37, ADR-0002):
  - After migrations and before accepting requests, the backend takes a session-level PostgreSQL advisory lock (`0x446174614F726231`) on a dedicated connection outside the pool.
  - Only then does it create its `ApplicationRunId` (in `status`), the owner that claims will record.
  - A second backend on the same database fails to start with a short report naming only the database.
  - A check every 5 seconds confirms the lock is still held. If it is lost, the backend logs it and shuts down.
- Storage root setting (Milestone 4, #22): `dataorbit.storage.root`, set with `DATAORBIT_STORAGE_ROOT`, is required. It must be an absolute path to an existing directory that DataOrbit can read, write and search. DataOrbit never creates it. An invalid value stops startup before any migration, with a report naming the setting but never the path. `dataorbit-app` builds the single `StorageService` bean (`LocalStorageService`) from it.
- Policy settings and revisions (Milestone 4, #38):
  - Settings for the upload maximum, the four CSV validation limits and the HOT/WARM thresholds, with the handbook defaults in `application.yml`. Every value is checked before any migration. The CSV field limit is also capped at what the parser can enforce.
  - The immutable `CsvValidationPolicy` and `ClassificationPolicy` are built once at startup.
  - After taking runtime ownership, the backend records the classification thresholds in `classification_policies`. Unchanged thresholds reuse the latest revision; changed ones add the next revision, and earlier revisions stay exact (CLS-03). The `ClassificationPolicy` in use is built from that recorded revision.
  - An untracked `config/application.yml` at the repository root can hold personal settings such as the storage root (see `docs/setup.md`).
- Initialize and upload claims (Milestone 4, #39):
  - `IngestionService.initialize` reserves a dataset in INITIALIZED. The filename is untrusted metadata (at most 1,024 characters, no control characters), and a declared size above the upload maximum is refused with nothing recorded.
  - The upload persistence port `UploadCommands` (in `status`) and its JdbcClient adapter: create, claim, commit STAGED, release and mark RECOVERY_REQUIRED.
  - Every state change is a conditional update on the dataset, state, attempt and run owner, and must change exactly one row. Otherwise it changes nothing and reports not found or conflict.
  - Each change commits together with its processing event.
  - Concurrent claims let exactly one win (UPL-01), and a stale attempt or another run's claim is rejected (UPL-02).
- Streaming upload and the upload endpoints (Milestone 4, #40):
  - `POST /api/v1/uploads/initialize` returns `201` with the dataset ID.
  - `PUT /api/v1/uploads/{datasetId}/content` takes `text/csv` only and streams the request body straight into staging (no multipart, no buffering). It answers `200` with the safe filename, size and SHA-256, and only after STAGED is committed.
  - Failures are settled from evidence: if storage holds nothing from the failed attempt, the claim is released (`413` for the size cap). Otherwise, or if the commit fails, the dataset becomes RECOVERY_REQUIRED and its bytes are kept (UPL-03).
  - Every error is the same JSON envelope with a stable code (API-01): `400`, `404`, `409`, `413`, `415`, `500`.
  - End-to-end tests over HTTP against PostgreSQL and a real storage folder: a full upload with matching SHA-256, a 50 MB upload, `409` for a duplicate or concurrent upload, `413` with nothing stored, and recovery after a failed commit.
- Processing-job claim and states (Milestone 5, #47):
  - `JobState` with the seven job states. The five non-terminal states are active, and only the approved transitions are allowed: the valid branch PENDING → VALIDATING → CLASSIFYING → STORING → COMPLETED, the invalid branch VALIDATING → QUARANTINING → COMPLETED, and any active state → FAILED.
  - The job persistence port `JobCommands` (in `status`) and its JdbcClient adapter: claim, advance, fail and find. COMPLETED is left to the final outcome commands, which also record the dataset's disposition.
  - A claim locks the dataset row, then creates a PENDING job only for a STAGED dataset with disposition NONE and no earlier job. The one-active-job index stays as a second guard. Of concurrent claims, exactly one wins (JOB-01).
  - Every later change is fenced on dataset, job, expected state and run owner, must change exactly one row, and commits with its `JOB_<state>` event or not at all (DB-02).
- Execute, valid and invalid paths (Milestone 5, #48 and #49):
  - `POST /api/v1/datasets/{datasetId}/execute` runs one job synchronously and answers `200` with `{jobId, datasetId, state}`. A dataset that is unknown gets `404`. One that is not STAGED, already has a job, or already has a disposition gets `409 PROCESSING_CONFLICT`; of concurrent calls, exactly one runs (JOB-01).
  - `WorkflowService` (in `workflow`) runs a short claim, the long work with no transaction open, then one short final commit. Each step's state commits before the step starts.
  - Valid path: validate, classify with the recorded policy revision (provenance: policy, size, tier and time on the job), verified copy to the tier, then one transaction that completes the job, marks the dataset STORED, appends `JOB_COMPLETED` and creates a PENDING `STAGING_CLEANUP` task.
  - Invalid path: an INVALID file is copied to quarantine and the job COMPLETES. The same kind of transaction marks the dataset QUARANTINED with an expiry exactly seven days after the commit, records the issue codes (never CSV content) and creates `STAGING_CLEANUP` and `QUARANTINE_EXPIRY` tasks.
  - The outcome commit accepts a copy only if its size and SHA-256 equal the staged facts. Any failing statement rolls back every fact (DB-01).
  - Operational failures end the job FAILED with a fixed, safe diagnostic and staging kept. These are a validation read error (never reported as INVALID), a classifier defect (no fallback tier), and a failed or mismatched copy. Execute never deletes anything.
- Status and read endpoints (Milestone 5, #50):
  - `GET /api/v1/datasets/{id}/status` reads committed state for polling. It returns upload state, disposition, the latest job and its state, tier, a fixed `currentStep` (never a percentage), a safe `lastError` and `cleanupPending`. It is never rebuilt from events.
  - `GET /api/v1/datasets` (newest first) and `GET /api/v1/datasets/{id}`. `GET /api/v1/datasets/{id}/jobs` (every attempt, oldest first, with classification provenance but not the run owner). `GET /api/v1/datasets/{id}/events` (commit order, payloads as JSON).
  - Paged reads take `page` (default 0) and `size` (default 20, at most 100) and return `items`, `page`, `size`, `totalItems` and `totalPages`. Anything malformed or out of range is `400`.
  - `GET /api/v1/datasets/{id}/download` streams only a STORED dataset (API-02), as `text/csv` with an attachment filename. The stream is closed on every outcome. Unprocessed, quarantined or expired datasets get `409 DATASET_NOT_DOWNLOADABLE`. A retained object whose size no longer matches its record is not served.
  - The read-only port `StatusQueries` (in `status`) and its JdbcClient adapter. No response carries a storage reference, owner or local path.
- Durable maintenance tasks (Milestone 5, #51):
  - `MaintenanceService` (in `workflow`) runs due tasks from `maintenance_tasks`. A background thread runs it once the application is ready, then every `dataorbit.maintenance.interval` (default 30 s). `dataorbit.maintenance.enabled=false` turns it off; tests turn it off and run passes directly.
  - Claims are atomic (`FOR UPDATE SKIP LOCKED`) and fenced by run owner. Concurrent runners never hold the same task, and a stale owner cannot record an outcome. Each outcome commits with an event: `STAGING_CLEANED`, `QUARANTINE_EXPIRED`, `MAINTENANCE_RETRY_PENDING` or `MAINTENANCE_BLOCKED`.
  - Staging cleanup removes the staged source through `cleanupStaging`, which checks the retained copy's SHA-256 on every call. A failed cleanup never changes the job or disposition; status keeps `cleanupPending`.
  - Quarantine expiry runs only at or after the persisted expiry (MNT-01), and only once the dataset's staging cleanup is done. It inspects the quarantine object first. A finalized object with the expected SHA-256 is removed, then the dataset becomes EXPIRED in the same transaction that completes the task. The job stays COMPLETED.
  - A missing object counts as removed only when an earlier run left the task RUNNING, its recorded intent to remove it. Otherwise the task is BLOCKED (MNT-02).
  - A refusal or ambiguous evidence blocks the task with every object kept. Transient failures are retried after 1, 2, 4 and 8 minutes, then blocked.
- Startup reconciliation and controlled manual retry (Milestone 5, #52):
  - At startup, after runtime ownership and before Execute, retry or maintenance can run, `ReconciliationService` (in `workflow`) examines once every upload and job an earlier run left unfinished. It never reruns validation, classification or a copy, and never deletes anything.
  - An interrupted upload becomes `RECOVERY_REQUIRED` with its attempt and bytes kept. An interrupted job is first taken over, fenced on its previous owner (`JOB_RECONCILING` event), so the old run can never commit again.
  - A job interrupted before any copy is `FAILED` with staging kept. A job interrupted while storing or quarantining is judged from Storage inspection alone (JOB-02): one finalized copy matching the staged size and SHA-256, for a dataset with no other job, is recovered by the normal final commit; no copy means `FAILED`; a copy that cannot be attributed to the job means `FAILED` with every file kept. A damaged source or a partial, unreadable or mismatched object fails the job for review, keeps every object and blocks retry (`processing_jobs.retry_blocked`, migration V3).
  - `POST /api/v1/datasets/{id}/retry` claims a new job (new job ID) when every earlier job is `FAILED` and none is blocked; earlier jobs and events stay. Otherwise `409 PROCESSING_CONFLICT`. Of concurrent retries, exactly one wins.
- Browser upload and processing (Milestone 6, #58):
  - A typed API client for every V1 endpoint checks each response's shape, keeps nullable fields nullable, and turns the error envelope into an `ApiError` that carries its stable code.
  - The Upload Panel initializes a dataset, then streams the file with `XMLHttpRequest`. The progress bar comes only from the browser's upload-progress events, and the upload can be cancelled. The file is reported as staged only after the backend answers with its size and SHA-256.
  - **Process file** and **Retry processing** run Execute and retry. A lost response is reported as unknown and the page reads Status instead; a `409` shows the server's message. Nothing is retried automatically, and processing never shows a percentage.
- Pipeline diagram (Milestone 6, #59): a fixed React Flow (`@xyflow/react` 13.0.3) diagram of upload, validation, classification, storage and the quarantine branch. Each step's look comes from the server's committed status alone. A quarantined file never shows a classification, a tier appears only when the server reports one, and a failed job is not pinned on a step that Status does not name. The diagram cannot be rearranged. A keyboard-accessible list of the same steps opens each step's details, so the diagram is never the only way to read status.
- Status, inventory and history in the browser (Milestone 6, #60 and #61):
  - `useDatasetStatus` polls Status every 1.5 s while the server reports work in progress, or while an Execute or retry request is in flight. It never overlaps requests, stops at a state that will not change by itself, and clears its timer and aborts its request on unmount or when the dataset changes. A failed read is shown as a problem reading Status, never as a processing failure, and keeps the last answer.
  - The dataset table (newest first), the job attempts and the events are paged by the backend. A selected dataset shows its recorded step, error and cleanup state, the pipeline diagram, **Process file** or **Retry processing** when allowed, and **Download CSV** only when it is STORED.
  - UI-01 tests: after a lost Execute response the page shows the state the server recorded, without retrying and without a processing percentage; polling stops after unmount and after a terminal state.

### Changed

- ADR-0004 records the outcome: FastCSV 4.4.1 is the selected CSV parser, used by the `validation` module only. The parser experiment is frozen; its fixtures now live in the production conformance suite.

[Unreleased]: https://github.com/rakshitsharma0402/DataOrbit/compare/v1.0.0...HEAD
[1.0.0]: https://github.com/rakshitsharma0402/DataOrbit/releases/tag/v1.0.0
