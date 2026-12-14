# CLAUDE.md — working agreement for DataOrbit

This file is read at the start of every Claude Code session in this repository. Keep it accurate; update it when commands or conventions change.

## What this project is

DataOrbit V1 (released as `v1.0.0`): a local, single-user CSV ingestion, validation and tiered-storage system (Spring Boot modular monolith, PostgreSQL, local filesystem, React). DataOrbit V2, the core data platform, is in planning; its baseline is `docs/book/v2/DataOrbit-v2-Engineering-Book.md` and its work is tracked in the GitHub milestones prefixed "V2" (M0 to M6). It is a learning-oriented project built **milestone by milestone** in small, tested slices. Briefly explain new concepts as they appear (what a Maven module is, why a transaction boundary sits where it does) without turning replies into lectures.

## Source of truth, in order

1. `docs/book/v2/DataOrbit-v2-Engineering-Book.md`: the approved planning baseline for all V2 work (scope, architecture, roadmap, standards; section 10.15 covers authorship and attribution). Read only the sections a task needs. Where it changes a V1 rule, the change happens in the milestone it names, recorded by an ADR; until then the V1 rules below still apply to the running code.
   `docs/book/`: the approved V1 Architecture & Engineering Handbook, the reference for the existing V1 code. Approved invariants are not up for casual change.
   - Read the Markdown chapters in `docs/book/chapters/`, not the PDF. `docs/book/README.md` has a "which chapter for which work" table: before starting work on a component, read its chapter there.
   - Open `docs/book/DataOrbit-V1-Handbook.pdf` only to look at a diagram (each figure in the Markdown gives its PDF page) or to settle a doubt. The PDF is authoritative if the two disagree.
   - Do not load the whole handbook at once, and do not `@`-import it into this file.
2. `docs/adr/` — implementation-time decisions (JdbcClient + Flyway, advisory-lock ownership, attempt ID in object keys, parser deferred, versioning, Java 25 baseline).
3. `docs/engineering/GitHub-Engineering-Standard-v1.0.md` — workflow rules.
4. `docs/planning/` — milestones and backlog.

If code, handbook and ADRs disagree, stop and flag it. Do not silently pick one. A change that alters an approved invariant gets the `architecture change` label and review before implementation.

## Commands

Toolchain and local PostgreSQL setup: `docs/setup.md`. Keep this section current as Milestone 1 adds run commands (backend, frontend).

- Backend build and tests (the nine V1 modules and the V2 modules beside them, including the dependency-direction check and the v2 architecture test `ArchitectureTest`): `mvn -f backend/pom.xml verify`
- `validation` runs its tests twice: the default run, then the `bounded-memory` tests (`@Tag("bounded-memory")`) in a JVM capped with `-Xmx64m`, on generated inputs of up to 250 MB. CSV conformance fixtures are raw bytes in `backend/validation/src/test/resources/csv-conformance/` with SHA-256 in `expected.tsv`; add a fixture there with its checksum, never edit one in place. CSV dialect fixtures (v2: `;`, `|`, tab, leading `#` comment lines) follow the same rule in `backend/validation/src/test/resources/csv-dialects/` (`CsvDialectConformanceTest`). `formats` and `processing` also run their `bounded-memory` tests in a second `-Xmx64m` execution (JSON, JSON Lines and Parquet at 250 MB). `processing` holds embedded DuckDB (ADR-0009): its tests run with `--enable-native-access=ALL-UNNAMED`.
- `dataorbit-app` has an opt-in `large-file` profile (`mvn -f backend/pom.xml -P large-file verify`): `LargeFileEndToEndTest` (`@Tag("large-file")`, excluded from the default run) uploads, executes and downloads a generated 250,000,000-byte CSV in a JVM capped with `-Xmx128m` and writes heap and timings to `dataorbit-app/target/large-file-report.txt`. Run it when a change touches the upload, processing or download streams. The same profile runs `V2LargeFileIngestionTest` (`@Tag("large-file-v2")`) in a second JVM capped with `-Xmx256m`: two 250 MB v2 ingestions (without and with ten quality rules) and a download, with step timings and peak heap in `dataorbit-app/target/v2-large-file-report.txt` against the budgets of specification 08; run it when a change touches ingestion, formats or quality.
- Backup and restore (OPS-01): `scripts/backup.sh`, `scripts/restore.sh`, `scripts/verify-restore.sh` (bash 3.2 compatible, shared helpers in `scripts/lib/common.sh`); runbook `docs/operations/backup-and-restore.md`. Backups hold the runtime ownership lock, so the backend must be stopped; restores only go into a new, empty database and root.
- V2 API contract: the OpenAPI document of `/api/v2` is generated from the `web` controllers (each endpoint carries `@ApiContract`) and committed as `docs/api/openapi-v2.json`; `OpenApiDocumentTest` fails when they differ. After an intended API change, regenerate it: `mvn -f backend/pom.xml -pl dataorbit-app -am verify -Dtest=OpenApiDocumentTest -Dsurefire.failIfNoSpecifiedTests=false -Dopenapi.write=true`.
- V2 acceptance evidence per milestone: `docs/testing/v2-test-report.md`. `M3AcceptanceTest` measures the small-file ingestion budgets into `dataorbit-app/target/ingestion-budget-report.txt`. `M2AcceptanceTest` also measures catalog search over a generated 10,000-asset catalog (fails above p95 100 ms) and writes `dataorbit-app/target/catalog-search-report.txt`. First-administrator setup and v2 settings: `docs/setup.md`, section "V2 sign-in and settings".
- Show the module dependency graph: `mvn -f backend/pom.xml dependency:tree`
- Database: local PostgreSQL, `dataorbit` (development) and `dataorbit_test` (tests), both owned by role `dataorbit`. The backend needs `DATAORBIT_DB_PASSWORD` and `DATAORBIT_STORAGE_ROOT` (an existing absolute directory) set, or startup fails. Tests that need an empty database use `TemporarySchema` (a throwaway schema, dropped afterwards); never point a test at the development database.
- Migrations: `backend/dataorbit-app/src/main/resources/db/migration/V<n>__<description>.sql`. Never edit a merged migration; add a new version. JPA/Hibernate and jOOQ are banned by the build (ADR-0001).
- Run the backend (after `mvn -f backend/pom.xml package`): `java -jar backend/dataorbit-app/target/dataorbit-app-2.0.0-SNAPSHOT.jar`. It listens on `http://127.0.0.1:8080`; check it with `curl http://127.0.0.1:8080/api/v1/version`.
- Startup settings: `backend/dataorbit-app/src/main/resources/application.yml`. `server.address` must be a literal loopback IP and `dataorbit.frontend-origin` a loopback http(s) origin, or startup fails. Override with environment variables or `--name=value` arguments, never by committing real credentials.
- Frontend (`frontend/`, Vite + React + TypeScript 6, npm with exact versions and a lockfile): install `npm --prefix frontend ci`; dev server `npm --prefix frontend run dev` (always `http://127.0.0.1:5173`, the backend's allowed origin); checks `npm --prefix frontend run typecheck`, `run lint`, `test`, `run build`. TypeScript stays on 6.0.x until typescript-eslint supports 7. The V1 screens are served under `/v1` (`src/App.tsx`, calling the backend's `/api/v1` directly); the v2 web application (`src/v2/`) is everything else and calls `/api/v2` on its own origin, which the Vite server forwards to the backend. v2 UI rules: colours only from `src/v2/theme/tokens.ts` (the contrast test checks both themes against WCAG 2.2 AA), text only from `src/v2/i18n/messages.ts`, components from `src/v2/components/`, and every component test runs axe-core (`expectNoAxeViolations`). `src/v2/api/types.ts` mirrors `docs/api/openapi-v2.json`; `types.test.ts` fails when they drift. Byte uploads with progress go through `ApiClient.putBytes` (XMLHttpRequest, the only browser API that measures sent bytes); after a lost response a page reads the resource's status instead of sending again (`pages/ingestion/sendContent.ts`). Processing shows only the job's step and the measured progress the server sends (`useJobProgress`), never an invented percentage.
- CI (`.github/workflows/ci.yml`) runs the same checks on every pull request and push to `main`: job `backend` (JDK 25, PostgreSQL 18.6 service with `dataorbit_test`, Maven repository cache with a fallback key, `mvn verify` with retries on HTTP 429/503) and job `frontend` (Node 24: `npm ci`, typecheck, lint, test, build). Both are required on `main`. Actions are pinned to full commit SHAs; keep the version comment when updating.
- The API allows exactly one browser origin, `dataorbit.frontend-origin` (CORS for `/api/**`, methods GET, POST, PUT). Other origins get 403.
- The running application holds the database's runtime ownership lock (ADR-0002), so tests must never keep two application contexts open at once, except to test that rejection. Close every context the test starts; a `@SpringBootTest` class needs `@DirtiesContext` so the cached context closes after the class.
- Maintenance (staging cleanup, quarantine expiry) runs on a background thread every `dataorbit.maintenance.interval`. The test `application.yml` sets `dataorbit.maintenance.enabled: false`; tests call `MaintenanceService.runDue()` themselves.
- v2 jobs (specification 04) run on the embedded executor in `execution` (`EmbeddedJobExecutor`: one dispatcher, `dataorbit.jobs.concurrency` workers), started when the application is ready unless `dataorbit.jobs.enabled=false`. Tests that need determinism pass `dataorbit.jobs.enabled=false` and call `JobEngine.runAvailable()`; `DurableJobsTest` drives the engine directly with a test handler and a hand-moved clock. Every job transition must be one of T1 to T13 (`JobTransitionTest`). Runtime ownership (ADR-0002) lives in `execution.infrastructure`.
- v2 ingestion (`ingestion.api`, beside the V1 upload service in the module's root package until M6): `IngestionApiTest` drives create, content, submit, the job (`JobEngine.runAvailable()`) and maintenance (`DefaultMaintenanceTasks.runDue()`); `IngestionRecoveryTest` covers abandoned uploads, job reconciliation and the carried-over V1 upload-state constraints. Workspace object keys are part of the storage contract (`WorkspaceObject.objectKey()`, ADR-0019) so recovery can name what an abandoned attempt may have written.
- v2 quality (`quality`): rule checks and profiling are pure (`quality.domain.RecordEvaluation`, one record at a time) and run in a second `-Xmx64m` execution too (`QualityBoundedMemoryTest`); `QualityApiTest` covers rule sets, reports and profiles through ingestion. The quality module never depends on catalog: the web layer checks that the asset exists before defining rules.
- v2 pipeline definitions (`pipelines`, specification 06): `DefinitionValidator` parses (YAML 1.2 core schema with snakeyaml-engine, strict JSON), validates against the bundled copy of `docs/design/v2/pipeline/pipeline-definition.schema.json` (keep it equal to the document; `DefinitionSchemaTest`) and applies the semantic rules; SQL checks go through `processing.api.SqlInspector` (DuckDB's parser), never text matching. The examples in `docs/design/v2/pipeline/examples/` are the fixtures of `DefinitionValidatorTest`: change an example, its expected result and the validator in the same pull request. `pipelines` tests run with `--enable-native-access=ALL-UNNAMED` (DuckDB). `PipelineApiTest` covers the `/pipelines` endpoints.
- Review actions and live progress (#110): `ReviewAndProgressTest` produces a `RECOVERY_REQUIRED` job by changing the staged bytes behind it, a `RECOVERY_REQUIRED` upload through `UploadRecovery`, and `BLOCKED` tasks by changing bytes before cleanup; it also reads progress over a real WebSocket. `LiveUpdates` is the `JobProgressListener`.
- In tests that start the application with custom settings, pass them as command-line arguments (`SpringApplicationBuilder.run("--name=value")`). `SpringApplicationBuilder.properties(...)` only sets defaults, which `application.yml` overrides.

Each module's allowed DataOrbit dependencies are an allow-list in its `pom.xml` (`enforce-module-direction`, Maven Enforcer `bannedDependencies`). Change a module's dependencies only together with that allow-list, and only as chapter 05 permits.

## Architecture invariants (do not violate)

- Maven modules with an **acyclic** dependency graph: the nine V1 modules and the V2 modules of `docs/design/v2/01-module-map.md` (ADR-0017). Each module's allow-list is in its `pom.xml`. In V2 modules only `api` packages cross module boundaries and SQL names only the module's own prefixed tables (`ArchitectureTest`). `dataorbit-app` only assembles; no business logic there, and no new class that is not `@Configuration`. Classification receives its policy by injection; it never reads configuration.
- Business contracts use `StorageReference(provider, objectKey)`, never an absolute `Path`. The storage port has exactly the ten operations of ADR-0018 (`StorageApiBoundaryTest`); v2 objects live under `workspaces/<workspaceId>/` (asset versions, job artifacts, ingestion uploads; ADR-0019), V1 keys stay readable. Only `storage-local` turns a key into a filesystem path. No traversal, no escaping symlinks. The user's filename is never part of an object key.
- Never hold a database transaction across file I/O: short claim transaction, then external work, then short final commit. Dataset update, job completion, event and cleanup task commit **atomically**.
- Order for retention: stream to temp, verify size and SHA-256, finalize, commit to PostgreSQL, **then** clean up staging. Never delete the source on uncertain evidence.
- Every claim is conditional and fenced (dataset, state, attempt, run owner) and must verify that exactly one row changed.
- Never infer safety from elapsed time or file age. Ambiguous evidence means `RECOVERY_REQUIRED` or a `BLOCKED` task, with bytes preserved.
- Invalid CSV content is not an operational failure: a quarantined invalid file completes its job. Upload state, job state and dataset disposition are separate dimensions; never collapse them.
- Stream everything: no `readAllBytes()` on uploads, close every stream (try-with-resources), enforce limits during tokenization, not after.
- The UI shows real upload progress only for browser transfer. Never invent processing percentages. A lost response is uncertainty: check Status before assuming failure.
- Classification boundaries use exact decimal bytes (1 MB = 1,000,000). The record limit is 4,194,304 bytes (binary). Name constants clearly so these are never confused.
- Do not log raw CSV content, secrets or full local paths in user-visible text. Public errors use stable codes, no stack traces.

## Workflow

- `main` only; branches are `<type>/<short-description>` (see `CONTRIBUTING.md`). Do not create `develop`.
- Conventional Commits `type(scope): description`; one logical change per commit.
- Pull requests use **merge commits**. Never squash. Never delete merged branches.
- Titles for issues: `[FEATURE]`, `[BUG]`, `[TASK]`, `[RESEARCH]`, `[DOCS]`. No priority labels or fields.
- Work one backlog slice at a time. A milestone is complete only when its acceptance evidence (see `docs/planning/milestones.md`) is demonstrated, not when classes exist.
- Add tests with the code. Use the handbook's test IDs in test names where they apply. Destructive or crash-simulating tests use temporary roots only.
- Update `CHANGELOG.md` for notable changes; update this file and the README when commands or layout change.

## Do not

- Commit secrets, credentials or real connection strings.
- Edit the handbook (PDF or chapters) except to fix a Markdown conversion error against the PDF.
- Add dependencies, frameworks or modules the handbook and ADRs do not call for without raising it first.
- Present illustrative handbook snippets (SQL, DTOs, records) as final; they are shapes to implement and test.
- Claim something works until a test or a run demonstrates it.
