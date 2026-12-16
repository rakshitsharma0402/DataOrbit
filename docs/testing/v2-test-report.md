# DataOrbit v2 test report

Acceptance evidence of each V2 milestone (book section 9.12). A milestone is complete when the evidence in its section is demonstrated, not when its classes exist. The V1 report stays in [v1-test-report.md](v1-test-report.md).

## M1 — Platform Kernel and Workspaces

- Issues: #96 (module skeleton, boundary checks, platform foundations), #97 (accounts, sessions, workspaces, roles), #98 (`/api/v2` foundation), #99 (design system and application shell), #100 (this evidence).
- Completion criterion (book 9.4): a signed-in user works inside a workspace, sees live updates, and every resource carries workspace context.

### How to reproduce

```bash
mvn -f backend/pom.xml verify          # backend, with ArchitectureTest and the OpenAPI comparison
npm --prefix frontend ci
npm --prefix frontend run typecheck
npm --prefix frontend run lint
npm --prefix frontend test             # includes the axe-core and contrast checks
npm --prefix frontend run build
```

Both run in CI (`backend` and `frontend` jobs) on every pull request.

### Results

| Suite | Tests | Result |
|---|---|---|
| Backend, all modules (`mvn verify`, `validation` counted with its bounded-memory run) | 837 (V1: 761) | Pass; 2 skipped because this run was as `root` (the two unreadable-file tests of V1, which run in CI) |
| Frontend (`vitest`) | 142 (V1: 53) | Pass |

### Acceptance items

| Item (issue #100 and book 9.4) | Evidence |
|---|---|
| A test signs in, selects a workspace, receives a live update and cannot read another workspace's resources | `M1AcceptanceTest`: sign-in, the session lists only the account's workspace, reads inside it, a `identity.membership.added` event arrives over `/api/v2/ws`, the other workspace answers `404 WORKSPACE_NOT_FOUND` without revealing its name and refuses a subscription with `FORBIDDEN` |
| Every resource carries workspace context | Workspace resources sit under `/api/v2/workspaces/{workspaceId}` (`WorkspaceContext` built from the path only, `CurrentSession`); `M1AcceptanceTest` checks that no membership event lacks its workspace; `IdentityApiTest` checks `404` for workspaces of which the caller is not a member |
| Sessions | `IdentityApiTest`: `HttpOnly`, `SameSite=Strict` cookie holding a random token whose hash only is stored; idle and absolute expiry (`SESSION_EXPIRED`); sign-out, password change and disabling end sessions; `LiveUpdatesTest`: sign-out closes the live connection with `4401` |
| CSRF and origin | `IdentityApiTest`: unsafe methods without or with a wrong `X-CSRF-Token` get `403 CSRF_TOKEN_INVALID`, another origin gets `403 FORBIDDEN`; `LiveUpdatesTest`: a handshake from another origin is refused |
| Login rate limiting | `IdentityApiTest`: per-username and per-client limits answer `429 LOGIN_RATE_LIMITED` with `Retry-After`; `RateLimitWindowTest` |
| Passwords | `IdentityApiTest` and `PasswordHasherTest`: PBKDF2-HMAC-SHA256 with a per-password salt; no password in responses, events or logs |
| Error bodies | `ApiFoundationTest`: malformed JSON, unknown fields, bad identifiers and unknown paths answer problem+json with a code and correlation ID, and never a stack trace, local path, session token or password |
| Roles and permissions | `RolePermissionsTest` (the permission table of specification 05), `IdentityApiTest` (administrator, member and viewer; the last administrator cannot be removed or demoted) |
| Transactional outbox | `OutboxRelayTest`: events of a rolled-back transaction are never delivered; delivery in `sequence` order; rows are marked only after every listener; redelivery after a listener failure or a crash is ignored by idempotent listeners; housekeeping removes old rows |
| Idempotency | `ApiFoundationTest`: a repeated `POST` with the same `Idempotency-Key` returns the first response byte for byte and creates nothing new; the same key with another request is `409 IDEMPOTENCY_KEY_REUSED` |
| WebSocket | `LiveUpdatesTest`: handshake without a session refused with `401` before the upgrade; subscription authorization; ordered events; a workspace the account cannot read never sends it events; removing the membership closes with `4403` |
| OpenAPI | `OpenApiDocumentTest`: the generated document equals the committed `docs/api/openapi-v2.json`; every endpoint documents its permission and error codes; the frontend's `types.test.ts` checks the frontend types against the same file |
| Module boundaries | `ArchitectureTest` and `ModuleBoundariesTest`: only `api` packages cross modules, SQL names only the module's own tables, `dataorbit-app` only assembles; Maven Enforcer allow-lists per module |
| Correlation IDs, health and metrics | `SecurityEndToEndTest` (every log line of a request carries its ID), `HealthAndMetricsTest` (`/actuator/health` public, metrics for platform administrators only) |
| User interface: keyboard and screen readers | `components.test.tsx`: every component passes axe-core; dialog focus trap, Escape and focus return; tab arrow keys; sortable headers and pager as buttons; errors announced with their fields; badges carry text and a symbol |
| User interface: WCAG 2.2 AA contrast in both themes | `tokens.test.ts`: every text pair at least 4.5:1 and every control boundary and focus ring at least 3:1, light and dark (jsdom cannot compute colours, so contrast is checked on the tokens) |
| Session expiry returns to login without losing the route | `V2App.test.tsx`: a 401 in the middle of work goes to login with the route kept and returns to it after signing in; a signed-out visit to a deep link does the same |
| Workspace switcher shows only the user's workspaces | `V2App.test.tsx` |
| Live-update indicator pauses and recovers | `liveUpdates.test.ts` (backoff from 1 s to 30 s, re-fetch after reconnect, no reconnect after `4401`/`4403`) and `V2App.test.tsx` |
| Documentation | README (v2 web application, first administrator), `docs/setup.md` ("V2 sign-in and settings": first-administrator setup and every new setting), CLAUDE.md (v2 commands, OpenAPI regeneration, UI rules), specifications 05 and 09 updated, CHANGELOG |

### Manual check

Against a backend started with a first administrator and the Vite development server, a headless Chromium was sent from `/admin` to the login page, signed in and returned to `/admin`, showed "Live updates on" (the WebSocket through the Vite forwarding), created an account, saw a membership event arrive on the overview without reloading, and rendered the members page in the dark theme. The only console errors were the expected `401` answers of the session check before signing in.

### Known gaps carried forward

- Adding a member takes an account ID; an account search for workspace administrators comes with the list endpoints of later milestones (specification 09).
- `/api/v2` and `/api/v1` are both served until M6, as specification 05 plans; the V1 screens are under `/v1` in the frontend.

## M2 — Asset Catalog, Storage and Formats

- Issues: #101 (storage contract), #102 (catalog: assets, versions, search, deletion with retention), #103 (format providers), #104 (schemas, change detection and version upload), #105 (catalog screens), #106 (this evidence).
- Completion criterion (book 9.5): users can register, store, version, discover and delete supported data assets.

### How to reproduce

The commands of M1 cover M2. The search measurement runs inside the default backend build (`M2AcceptanceTest`) and writes its table to `backend/dataorbit-app/target/catalog-search-report.txt`.

### Results

| Suite | Tests | Result |
|---|---|---|
| Backend, all modules (`mvn verify`, `validation`, `formats` and `processing` counted with their bounded-memory runs) | 924 (M1: 837) | Pass; 2 skipped because this run was as `root` (the two unreadable-file tests of V1, which run in CI) |
| Frontend (`vitest`) | 164 (M1: 142) | Pass |

### Acceptance items

| Item (issue #106 and book 9.5) | Evidence |
|---|---|
| Versions of CSV with a dialect, JSON, JSON Lines and Parquet assets are registered, found by search and one is deleted through purge | `M2AcceptanceTest.assetsInEveryFormatAreVersionedFoundAndDeletedThroughPurge`: a `|`-separated CSV with a `#` comment line (two versions, the second adding a column), a JSON Lines, a JSON array and a Parquet asset are uploaded through `/api/v2`; search by text, tag, type and name order finds them; the first CSV version is deleted, keeps its bytes during the retention window, and the purge task then removes them and marks it `PURGED` while version 2 stays downloadable |
| Catalog search measurement | `M2AcceptanceTest.catalogSearchMeetsItsBudgetOver10000AssetsAnd100000Versions`, below |
| Storage contract | `StorageApiBoundaryTest` (the ten operations of ADR-0018), `storage-local` tests for workspace keys, verified removal and object inspection; V1 keys stay readable |
| Format checks | `CsvDialectConformanceTest` (dialect fixtures with SHA-256), `CsvFormatProviderTest`, `JsonFormatProviderTest`, `ParquetFormatProviderTest` (including the DuckDB sandbox refusing other files, network, extensions and configuration changes); bounded-memory runs at 250 MB in a 64 MiB heap for CSV, JSON, JSON Lines and Parquet |
| Schemas and change detection | `VersionUploadApiTest` (a schema stored once per fingerprint, added, retyped and nullability changes recorded with a `formats.schema.changed` event; invalid, oversized or mismatching content leaves no version and no bytes), `SchemaCanonTest` |
| Catalog rules | `CatalogApiTest`: unique live names, tag rules, optimistic updates (`428` without `If-Match`, `409 STALE_RESOURCE`), workspace isolation of search, `DeletionGuard` refusal, a changed object blocks the purge and is kept |
| Catalog screens | `catalog.test.tsx`: search and filter parameters, sorting, viewer without write actions, deletion after a confirmation that returns focus on Escape and shows the purge date, stale edits, upload with a declared dialect and the problems of invalid content listed by line, schema and schema changes; axe-core on every page and dialog |
| Documentation | Specifications 01 (catalog uses formats; formats uses validation until M6; DuckDB scratch exception) and 05 (upload endpoint, new error codes), ADR-0018, ADR-0009 amendment, `docs/setup.md` (catalog and processing settings), `docs/api/openapi-v2.json`, CHANGELOG |

### Catalog search measurement

Specification 08 asks for a page of 50 over 10,000 assets and 100,000 versions in one workspace, p95 ≤ 100 ms. The test generates that catalog in SQL (20 tags, two per asset, half the assets owned by one account, ten versions each), warms up, then sends 100 requests per query shape over HTTP from one client. Machine: 4 vCPU Intel Xeon at 2.30 GHz, PostgreSQL 16 on the same host.

| Query | p50 ms | p95 ms | p99 ms | max ms |
|---|---|---|---|---|
| Default page (updated, newest first) | 5.6 | 7.3 | 9.5 | 9.8 |
| Text matching one name | 19.4 | 22.3 | 24.6 | 24.8 |
| Text matching 3,334 descriptions | 11.4 | 13.9 | 15.2 | 16.9 |
| Tag | 8.8 | 11.6 | 14.2 | 15.4 |
| Owner and type | 5.8 | 8.5 | 15.7 | 18.5 |
| Sorted by name, page 41 | 5.4 | 7.6 | 9.0 | 9.5 |
| Tag and text | 8.4 | 12.1 | 13.7 | 15.4 |
| **All shapes** | **7.9** | **19.8** | **22.1** | **24.8** |

The first measurement showed name-sorted deep pages at p95 75 ms: the tag list and version counts of every asset skipped by `OFFSET` were computed before the page was cut. The search now chooses the page's rows first and computes those columns for them only (`JdbcCatalogRepository.search`). The budget stays at p95 ≤ 100 ms; the test fails above it, and the 25 % rule of specification 08 applies to later changes against the 19.8 ms measured here.

### Manual check

Against a backend and the Vite development server, a headless Chromium created an asset, saw an invalid upload rejected with its line, uploaded two `;`-separated CSV versions with `#` comment lines, saw the schema change (column added, type widened, empty values now found) on the version page, deleted the version and saw its purge date, edited the tags and found the asset by search, in the light and dark themes. The only console errors were the expected `401` of the session check before signing in and the `422` of the invalid upload.

### Known gaps carried forward

- Versions are uploaded directly to an asset in M2; M3 ingestion adds staged uploads with byte progress, quality rules and review.
- The upload dialog shows no byte progress, since `fetch` reports none; the M3 ingestion page uploads with progress.
- `formats` uses the V1 `validation` module for CSV until the V1 workflow is retired in M6.

## M3 — Unified Ingestion and Data Quality

- Issues: #107 (durable jobs), #108 (connector contract and ingestion), #109 (quality rules, reports and profiles), #110 (live progress and review actions), #111 (ingestion, review and quality screens), #112 (this evidence).
- Completion criterion (book 9.6): files in the supported formats are ingested through one path with validation, quality checks and recovery, and progress and review are visible in the web application.

### How to reproduce

The commands of M1 cover M3. `M3AcceptanceTest` runs inside the default backend build and writes the small-file budgets to `backend/dataorbit-app/target/ingestion-budget-report.txt`. The 250 MB budgets need the opt-in profile: `mvn -f backend/pom.xml -P large-file verify` ([large-file run](large-file-run.md), section "v2 ingestion run").

### Results

| Suite | Tests | Result |
|---|---|---|
| Backend, all modules (`mvn verify`, bounded-memory runs counted) | 992 (M2: 924) | Pass; 2 skipped because this run was as `root` (the two unreadable-file tests of V1, which run in CI) |
| Frontend (`vitest`) | 195 (M2: 164) | Pass |
| `large-file` profile: `LargeFileEndToEndTest` (V1, `-Xmx128m`) and `V2LargeFileIngestionTest` (`-Xmx256m`) | 2 | Pass |

### Acceptance items

| Item (issue #112 and book 9.12) | Evidence |
|---|---|
| End-to-end ingestion of CSV, JSON, JSON Lines and Parquet with quality reports | `M3AcceptanceTest.filesInEveryFormatAreIngestedWithQualityReportsAndProfiles`: for each format, a first file creates the asset, one rule is defined, a second file becomes version 2 with a report (`FAILED` for the CSV with a repeated ID and the JSON Lines with an empty value, `PASSED` for JSON and Parquet), a profile, a schema and `INGESTED_FROM` lineage edges; a `|`-separated CSV with `#` comment lines uses its declared dialect. Also `IngestionApiTest`, `QualityApiTest` |
| Failure-injection results | `M3AcceptanceTest.injectedFailuresEndInTheSpecifiedStatesWithBytesKept`: invalid content completes the job and quarantines the file with its issues and expiry; staged bytes changed behind a job lead to `RECOVERY_REQUIRED` and closing it keeps the bytes; a cancel before the run wins and the staged upload can be submitted again; a wrong `X-Content-SHA256` is refused and leaves nothing staged. Recovery after a crash: `IngestionRecoveryTest` (abandoned uploads with missing, complete or partial staging objects, job attempts of a run that is gone, the carried-over V1 upload-state constraints), `DurableJobsTest` (T1 to T13, deadline, cancel racing finalize, retry backoff, reconciliation never by elapsed time), `ReviewAndProgressTest` (retry refused until the evidence is clean, discard only with measured evidence, `BLOCKED` tasks retried or closed) |
| Peak heap within the specification 08 budget | `V2LargeFileIngestionTest`: 121.4 MiB peak with `-Xmx256m` for two 250 MB ingestions and a download (budget ≤ 160 MiB) |
| Ingestion budgets measured | Below |
| Results recorded in the large-file run document | [large-file run](large-file-run.md), "v2 ingestion run" |
| Screens | `ingestion.test.tsx` and `quality.test.tsx` (new ingestion with measured upload progress and the lost-response check, request page with live step and measured progress, quarantine, review queue, rules editor, report and profile; axe-core on every page and dialog) |
| Documentation | Specifications 02, 04 and 05, ADR-0019, `docs/api/openapi-v2.json`, CLAUDE.md, CHANGELOG |

### Ingestion budgets

Same machine as M2 (4 vCPU, PostgreSQL 16 on the same host). Jobs run by `JobEngine.runAvailable()`, so the times exclude the executor's polling delay; the M6 release run measures with the executor on.

| Budget (specification 08, section 4) | Measured | Result |
|---|---|---|
| Small file (1 KB) end to end, sequential: p95 ≤ 100 ms, ≥ 15 per second | p95 35.5 ms (median 24.5 ms), 38.2 per second over 200 ingests | Met |
| State-changing request that only writes rows: p95 ≤ 50 ms | create p95 7.1 ms, submit p95 6.2 ms | Met |
| Single-resource read, warm: p95 ≤ 15 ms, p99 ≤ 50 ms | `GET` ingestion request p95 2.7 ms, p99 3.9 ms | Met |
| Invalid 10 MB file quarantined: ≤ 0.25 s | 0.146 s | Met |
| Heap for 250 MB upload, ingestion and download: passes with `-Xmx256m`, peak ≤ 160 MiB | 121.4 MiB | Met |
| 250 MB CSV without quality rules, submit to `SUCCEEDED`: ≤ 3.0 s | 5.7 s (2.6 s without the quality pass) | Not met |
| 250 MB CSV with profiling and 10 rules: ≤ 6.0 s | 8.1 s | Not met |
| Download of a 250 MB version: ≤ 0.5 s | 0.7 s (V1 on this machine: 0.6 s) | Within the 25 % rule against V1 on this machine |

### Known gaps carried forward

- The two 250 MB ingestion budgets are not met. Validation with schema detection is within budget (2.2 to 2.7 s against V1's 1.8 s Execute on this machine); the second streaming pass that profiles every record and checks the rules costs 3.0 s without rules and 5.0 s with ten. Checking quality in the same pass as validation is the planned fix, tracked for M6 hardening; until then the numbers above are the reference for the 25 % rule.
- Four parallel 10 MB ingestions and upload throughput from an external client are measured in the M6 release run beside V1 1.0.0.

## M4 — Pipelines and Batch Execution

- Issues: #113 (pipeline definitions), #114 (pipeline runs), #115 (SQL nodes), #116 (schedules), #117 (pipeline screens), #118 (this evidence).
- Completion criterion (book 9.7): users can define, validate, schedule, execute, monitor and recover batch pipelines.

### How to reproduce

The commands of M1 cover M4. `M4AcceptanceTest` runs inside the default backend build and writes the pipeline overhead to `backend/dataorbit-app/target/pipeline-budget-report.txt`. The DuckDB SQL budget needs the opt-in profile: `mvn -f backend/pom.xml -P large-file verify` ([large-file run](large-file-run.md), section "v2 pipeline run").

### Results

| Suite | Tests | Result |
|---|---|---|
| Backend, all modules (`mvn verify`, bounded-memory runs counted) | 1,057 (M3: 992) | Pass; 2 skipped because this run was as `root` (the two unreadable-file tests of V1, which run in CI) |
| Frontend (`vitest`) | 221 (M3: 195) | Pass |
| `large-file` profile: `V2LargeFilePipelineTest` (`-Xmx256m`) | 1 | Pass |

### Acceptance items

| Item (issue #118 and book 9.12) | Evidence |
|---|---|
| Define and validate | `DefinitionValidatorTest` (the examples of specification 06 as fixtures, YAML and JSON), `PipelineApiTest` (create, publish, drafts, activate, `/validate`, the graph), `SemanticRulesTest`, `DefinitionSchemaTest` |
| A scheduled SQL pipeline runs on an ingested asset and registers its output | `M4AcceptanceTest.aScheduledSqlPipelineRunsOnAnIngestedAssetAndRegistersItsOutput`: a CSV is ingested; a pipeline with a SQL node (`$minimum` bound) and a one-time schedule three seconds ahead is created; the application's own `ScheduleTicker` (every second) and job executor start and run it with nothing driven by the test; the run has trigger `SCHEDULE` and the schedule's parameter values, the SQL node returns the expected two groups, and the Parquet output is registered as version 1 with its schema, `sourceJobId` and a `DERIVED_FROM` lineage edge. Also `PipelineScheduleTest` (time zones, daylight-saving changes, a slot missed during downtime runs once, a busy pipeline skips its slot) |
| Recovery after a restart mid-run is demonstrated | `M4AcceptanceTest.aRunInterruptedByARestartIsReconciledAndThePipelineRunsAgain`: the first application claims a run, writes its output object and records the step, and is then stopped before the finalize transaction; a new application starts on the same database and storage root (`V2Api.restart`), its executor reconciles the attempt from the evidence alone (run `FAILED` with `JOB_INTERRUPTED`, the step that ran `INTERRUPTED`, the rest `SKIPPED`, the recorded output removed after its size and SHA-256 matched, nothing registered), and a new run of the pipeline succeeds. The case of an object that cannot be proven the attempt's own (kept, `RECOVERY_REQUIRED`) is in `PipelineRunTest` |
| Execute: native operations, SQL, quality, write, retries, timeouts, cancel | `PipelineRunTest` (every native operation over the four formats, SQL with bound parameters and injection attempts, plan errors before queueing, a blocking quality check, a node timeout with retries), `DuckDbTransformationEngineTest` (sandbox, refused queries, memory limit and spill), `DurableJobsTest` (cancel, deadlines, retries) |
| Monitor | Run history and details at `GET .../runs` and `.../runs/{runId}`; screens in `pipelines.test.tsx` (list, definition with validation results, read-only graph from the stored definition with its text alternative, versions, schedules, runs, run detail updating live from WebSocket progress and events; axe-core on every page and dialog) |
| Method and raw results recorded | Below, and [large-file run](large-file-run.md), "v2 pipeline run" |
| Documentation | Specifications 05, 06, 08 and 09, `docs/api/openapi-v2.json`, `docs/setup.md`, CLAUDE.md, CHANGELOG |

### Pipeline budgets

Same machine as M3 (cloud Linux container, 4 vCPU, OpenJDK 25.0.5).

| Budget (specification 08, section 4.4) | Measured | Result |
|---|---|---|
| Pipeline run overhead: ≤ 500 ms per node beyond the engine's own time | Median 25.1 ms per node (max 25.6 ms) over 5 runs after a warm-up, 10-node native pipeline (9 transforms and a CSV write) over a 999,976-byte CSV of 19,999 rows. Request to `SUCCEEDED` median 0.425 s; `POST /runs` (check, plan, queue) median 0.076 s; the steps' own times median 0.173 s. Overhead = request to `SUCCEEDED` minus the sum of step times, divided by 10 | Met; final |
| DuckDB SQL on a 250 MB CSV into Parquet, `memory_limit` 512 MiB, process RSS ≤ 1.25 GiB | 11.9 s run request to `SUCCEEDED` (first run 12.2 s), 887 MiB peak RSS. The same input through a `count(*)` query takes 11.0 s, so loading the input is most of the time | Provisional 10 s replaced by the final ≤ 15 s (measurement plus the 25 % margin); RSS met |

Jobs run by `JobEngine.runAvailable()`, so the times exclude the executor's polling delay, as in M3.

### Known gaps carried forward

- Loading a CSV input into DuckDB through the format's strict reader takes about 11 s for 250 MB. Loading with fewer conversions per value is an M6 hardening candidate beside the single-pass quality check of M3.
- The pipeline list reads each pipeline's schedules and last run with one request each per row (specification 09, section 4).

## M5 — Lineage, Delivery and Audit

- Issues: #119 (lineage API and graph), #120 (file export and verified download), #121 (audit log), #122 (overview projection and page), #123 (this evidence).
- Completion criterion (book 9.8): users can see how datasets are created and transformed, deliver results, and review who did what.

### How to reproduce

The commands of M1 cover M5. `M5AcceptanceTest` runs inside the default backend build. `LineageApiTest` writes the lineage budget to `backend/dataorbit-app/target/lineage-budget-report.txt` and `OverviewApiTest` the overview read budgets to `backend/dataorbit-app/target/overview-budget-report.txt`.

### Results

| Suite | Tests | Result |
|---|---|---|
| Backend, all modules (`mvn verify`, bounded-memory runs counted) | 1,072 (M4: 1,057) | Pass; 2 skipped because this run was as `root` (the two unreadable-file tests of V1, which run in CI) |
| Frontend (`vitest`) | 247 (M4: 221) | Pass |

### Acceptance items

| Item (issue #123 and book 9.12) | Evidence |
|---|---|
| An output is followed back to its source | `M5AcceptanceTest.anOutputIsFollowedToItsSourceDeliveredAndAudited`: a CSV is ingested and a SQL pipeline (`$minimum` bound) derives a Parquet output from it; `GET .../versions/1/lineage?direction=UPSTREAM` on the output returns the `DERIVED_FROM` edge of the run (its job and node) and the `INGESTED_FROM` edge from the uploaded `orders.csv`; the source's downstream graph and the run's provenance (`GET .../jobs/{runId}/lineage`) name both versions; deleting the source while the output is available is refused with `VERSION_IN_USE`. Also `LineageApiTest` (depth limits, deleted and purged versions, workspace isolation) and `lineage.test.tsx` (graph as keyboard links with its text alternative) |
| Export and download with integrity information | The same test exports the output (`EXPORT` job), finds the export `COMPLETED` with the version's SHA-256, and downloads it with `X-Content-SHA256` matching the bytes. Also `DeliveryApiTest` (changed bytes refused with `STORED_OBJECT_CHANGED` and the export `FAILED`, deleted versions neither downloadable nor exportable, reconciliation) and `delivery.test.tsx` |
| Audit entries are demonstrated | The same test reads the audit log filtered by the administrator: pipeline created, run requested, export requested and download served, each with its actor; the export's completion and the platform sign-in are recorded too. Also `AuditApiTest` (filters, paging, `afterSequence`, administrators only, one record per event, update, delete and truncate rejected) and `audit.test.tsx` |
| Overview | The same test reads the overview: two assets, two versions, storage equal to both versions' bytes, and one succeeded job each of `INGESTION`, `PIPELINE_RUN` and `EXPORT`. Also `OverviewApiTest` (counters equal to the owners' tables, a repeated event counted once, rebuilt after a reset and at restart) and `overview.test.tsx` |
| Documentation | Specifications 02, 03, 05 and 08, `docs/api/openapi-v2.json`, CLAUDE.md, CHANGELOG |

### Budgets

Same machine as M3 and M4 (cloud Linux container, 4 vCPU, OpenJDK 25.0.5).

| Budget (specification 08) | Measured | Result |
|---|---|---|
| Lineage graph query, depth 5, over 10,000 edges: p95 ≤ 200 ms | p95 12.6 ms, p50 10.1 ms over 10,001 generated edges, 100 requests through `GET .../lineage?depth=5` | Met |
| Overview read (single-resource read budget): p95 ≤ 15 ms, p99 ≤ 50 ms | p95 7.9 ms, p99 9.5 ms over 21,900 recorded counter changes (365 days, 30 counters, two workspaces), 200 requests | Met |
| The overview's two lists (list budget): p95 ≤ 30 ms | Latest ingestions p95 4.9 ms, latest failed jobs p95 3.6 ms | Met |

### Known gaps carried forward

- The overview counts only events recorded after the projection existed; a database upgraded from an earlier v2 build starts its counters at zero (the V1 migration of M6 decides how to seed them).
- Recorded overview changes and audit records are kept without a retention limit; retention policies per category are v3 (specification 02, section 2.11).

## M6 — Hardening and Release

- Issues: #124 (V1 data migration and rehearsal), #125 (retire `/api/v1`), #126 (Docker Compose package), #127 (release verification), #128 (dependencies, interface review, documentation), #129 (release).
- Completion criterion (book 9.9): the release requirements of book section 10.12 are met and `v2.0.0` is tagged. The evidence for each requirement is in "Release requirements" at the end of this section.

### Single-pass quality and validation (carried over from M3)

A CSV ingestion now reads its file once: the CSV provider hands each validated record to the quality rules and the profile (`DataFormatProvider.validate` with a `FieldSink`), so the job has no `EVALUATING_QUALITY` step for CSV. JSON, JSON Lines and Parquet keep the second pass. The same change speeds up the strict UTF-8 reader (ordinary characters are copied in bulk), CSV schema detection (values typed by column position) and the profile and `RANGE` checks (plain decimals compared as `long` values, the exact `BigDecimal` result kept for every other number). Tests: `CsvFormatProviderTest` (the fused records equal the reader's records, with a byte order mark, `#` comment lines, `;` and a multi-line quoted field; an invalid file is reported whatever the consumer saw), `ColumnStatsTest`, `RecordEvaluationTest` (`RANGE` gives the same failing lines on the fast and the general path), `ReviewAndProgressTest` (no quality step for CSV), and the CSV conformance and dialect fixtures, unchanged.

`V2LargeFileIngestionTest` (`-P large-file`, `-Xmx256m`), same container as M3 to M5:

| Budget (specification 08, section 4) | M3 | M6 | Result |
|---|---|---|---|
| 250 MB CSV without quality rules (profiling only), submit to `SUCCEEDED`: ≤ 3.0 s | 5.7 s | 2.88 s (validating with profile 2.46 s, storing 0.35 s) | Met |
| 250 MB CSV with profiling and 10 rules: ≤ 6.0 s | 8.1 s | 4.61 s (validating with rules and profile 4.24 s, storing 0.33 s) | Met |
| Peak heap for the two ingestions and a download, `-Xmx256m`: ≤ 160 MiB | 121.4 MiB | 127.9 MiB | Met |
| Download of a 250 MB version: ≤ 0.5 s | 0.7 s | 0.79 s | Unchanged code path; compared with V1 in the release run (25 % rule) |

### Faster CSV loading for pipeline SQL (carried over from M4)

A pipeline run loads a CSV input into DuckDB without building a map per record: the CSV reader hands each record's names and text values to the loader (`RecordReader.next(FieldSink)`), which finds each column's position once and appends the values in that order. JSON, JSON Lines and Parquet keep the general path. The strict UTF-8 reader's bulk copy (above) also helps here. Tests: `CsvFormatProviderTest` (the text path gives the same records as `next()`), `DuckDbTransformationEngineTest` and `PipelineRunTest` (every native operation over the four formats, unchanged).

`V2LargeFilePipelineTest` (`-P large-file`), same container:

| Budget (specification 08) | M4 | M6 | Result |
|---|---|---|---|
| DuckDB SQL on a 250 MB CSV input, run request to `SUCCEEDED`: ≤ 15 s | 11.9 s (load 11.0 s) | 8.70 s (load with a trivial query 8.19 s) | Met |
| Process peak RSS with DuckDB `memory_limit` 512 MiB: ≤ 1.25 GiB | 887 MiB | 915 MiB | Met |

About half of the remaining load time is DuckDB's appender (`flush`, value encoding) and half is CSV parsing.

### Browser end-to-end test (#127, book 8.6)

`frontend/e2e/lifecycle.e2e.ts` (Playwright, Chromium) runs the completion scenario of book section 2.9 in a real browser against the Docker Compose package, through Caddy over TLS: sign in, ingest a CSV and read its schema, quality report and profile, download it and compare its SHA-256, define two quality rules, ingest a second version (report with rule revision 1), create a SQL pipeline with a parameter, a blocking quality check and a one-time schedule, wait for the scheduled run (trigger `Schedule`, parameter `min_amount = 1`), open its Parquet output, follow it back through the lineage graph to the uploaded file, export it and download it with its SHA-256 checked, and find the quality, pipeline, export and download records in the audit log. CI job `deployment` runs it on every pull request after the deployment checks; it takes about 40 s.

### Security review (#127, book 8.14)

`SecurityV2Test` carries the V1 checks SEC-01 to SEC-07 ([V1 record](security-review.md)) over to `/api/v2`, each against the running application over HTTP:

| # | Claim | Result |
|---|---|---|
| SEC-01 | A hostile file name (`../../escape.csv`, `a/../../b.csv`, `/etc/passwd`, `C:\Windows\x.csv`, backslashes, percent-encoding, right-to-left override) is stored and downloaded normally; every object key is `workspaces/<workspaceId>/...` without the name; nothing is written outside the root; `Content-Disposition` has no separator, CR, LF or override character. A name with CR/LF, tab or NUL is refused with 400. | Pass after fix F1 |
| SEC-02 | An ID in a URL (`..`, encoded `../` and `..\`, non-UUIDs, encoded NUL) on asset, version download, workspace, upload, submit and export download answers 400 or 404 with a problem document, and nothing is created. | Pass |
| SEC-03 | With the workspace's directory replaced by a link to another directory, an upload fails safely and nothing is written through the link. | Pass |
| SEC-04 | A stored version replaced by a link to a file with the same bytes is never served (409 `STORED_OBJECT_CHANGED`) or exported (the export job is retried and copies nothing). | Pass |
| SEC-05 | Writes from `http://evil.example.com`, `http://localhost:5173` and `null` (ingestion, submit, export, delete, pipeline, sign-in) answer 403 without `Access-Control-Allow-Origin` and change no row; no session gives 401; a session without the CSRF token gives 403. | Pass |
| SEC-06 | Malformed JSON, invalid fields, an invalid pipeline, unknown resources, an unknown endpoint and a wrong method answer with a stable code and no path, stack trace, exception name, SQL, JDBC URL, password or server banner. | Pass after fix F2 |
| SEC-07 | A marker value in CSV cells and a pipeline parameter, through valid and quarantined ingestion, a pipeline whose quality check fails on it, an export, downloads and an internal failure, never appears in the log; neither does the database password. | Pass |

Accounts, sessions, CSRF, login rate limiting, roles and workspace isolation have their own tests: `IdentityApiTest`, `ApiFoundationTest`, and the workspace-isolation and permission cases of `CatalogApiTest`, `IngestionApiTest`, `PipelineApiTest`, `LineageApiTest`, `DeliveryApiTest` and `AuditApiTest`. The Compose package's checks (TLS, HSTS, only the proxy publishes ports, unprivileged users, `Secure` session cookie) run in `deploy/smoke-test.sh`.

| # | Finding | Severity | Resolution |
|---|---|---|---|
| F1 | An original file name with control characters (CR, LF, tab, NUL) was accepted; it is shown in screens, lineage and audit records, where a line break could forge a log line. | Low | Fixed: refused with 400 `INVALID` on `originalFilename` (`IngestionRules.filename`). |
| F2 | A method that no `/api/v2` endpoint accepts answered with the framework's default JSON instead of a problem document. Nothing leaked. | Informational | Fixed: 405 `METHOD_NOT_ALLOWED` problem document (`ApiNotFoundHandler`). |
| F3 | Found by the database drill below: when the database was unreachable during the session lookup, the servlet container's default error answered. | Low | Fixed: 503 `SERVICE_UNAVAILABLE` problem document (`ApiSecurityFilter`, `ApiSecurityFilterTest`). |

Dependencies: `npm audit` and `npm audit --omit=dev` report 0 vulnerabilities. The backend libraries are reviewed in the dependency update (#128). No critical or high finding is open.

### Failure drills (#127, book 8.8)

`deploy/failure-drills.py deploy/.env` breaks the running Compose stack one way at a time and checks the safe answer while it is broken and the recovery once it is mended. CI job `deployment` runs it after the browser test. Results on 2026-12-16 (local stack, the same in CI):

| Scenario (book 8.8) | Drill | While broken | After mending |
|---|---|---|---|
| Duplicate requests | Submit and upload the same request again | 409 `INGESTION_ALREADY_FINISHED`, 409 `UPLOAD_CONFLICT`; one job | — |
| Corrupted artifacts | Change one byte of a stored version on the volume | Download 409 `STORED_OBJECT_CHANGED`, no bytes sent | Byte restored: download 200 |
| Network interruption | Cut the connection halfway through a 20 MB upload | Upload state `INITIALIZED`, nothing staged | Sending the whole file again: 200, `REGISTERED` |
| Storage interruption | Make every directory of the workspace read-only | Upload 409, upload state `INITIALIZED` | Writable again: the file is `REGISTERED` |
| Application restart during execution, worker interruption | Kill the API process (`SIGKILL`) 0.3 s after submitting a 100 MB ingestion | — | After restart the job is reconciled and retried (attempt 2): `REGISTERED`, SHA-256 equal to the upload's |
| Database interruption | Stop PostgreSQL | Requests 503 `SERVICE_UNAVAILABLE` (F3); the API loses its runtime ownership lock and stops (ADR-0002); Compose restarts it | Database started: health `UP`, a new ingestion `REGISTERED` |

The other scenarios are covered by automated tests: invalid input (`IngestionApiTest` quarantine cases, `CsvConformanceTest`, `SecurityV2Test` SEC-07, the invalid file of the performance run), partial persistence (`IngestionRecoveryTest`, `PipelineRunTest` interrupted after a write, `DeliveryApiTest` reconciliation, the drill above), failed external integrations (v2 has no external integration besides the file-upload connector; a lost upload is the network drill; connectors to external systems come in v3), and corrupted artifacts in a backup (`scripts/verify-restore.sh` reports a changed byte, rehearsed in #126).

### Performance run against V1 1.0.0 (#127, specification 08, section 5)

V1 1.0.0 (tag `v1.0.0`, `-Xmx128m`) and v2 (`-Xmx256m`) on the same 4-vCPU container on 2026-12-16, each on its own empty database and storage root, with `v1_bench.py` and `v2_bench.py` and the files of `generate_csv.py`. Raw results: [`release-run-2026-12-16.json`](../design/v2/performance/release-run-2026-12-16.json). A v2 ingestion is timed from submit until its request has an outcome, the same span as V1's synchronous Execute.

| Budget (specification 08, section 4) | V1 1.0.0 | v2 | Result |
|---|---|---|---|
| Upload 250 MB: ≥ 150 MB/s and within 25 % of V1 | 0.64 s median of 7, back to back | 0.64 s median of 7 (390 MB/s) | Met |
| Ingestion of a valid 250 MB CSV, no rules: ≤ 3.0 s | Execute 2.18 to 2.39 s | 2.76 to 3.00 s, median 2.89 s of 6 (one run 4.74 s) | Met (median) |
| Small file, end to end: p95 ≤ 100 ms, ≥ 15 per second | p50 13.5 ms, p95 22.7 ms, 60.3 per second | p50 34.0 ms, p95 50.3 ms, 27.0 per second | Met |
| Four parallel 10 MB ingestions: ≤ 1.0 s wall | 0.37 s | 0.47 s | Met |
| Download 250 MB: ≤ 0.5 s | 0.19 to 0.22 s | 0.42 to 0.44 s (the size and SHA-256 are checked before streaming) | Met |
| Invalid 10 MB file quarantined: ≤ 0.25 s | 0.06 to 0.09 s | 0.04 to 0.08 s | Met |
| Single-resource reads p95 ≤ 15 ms, p99 ≤ 50 ms | p95 1.4 to 2.0 ms | asset 3.5, version 3.5, request 2.5, job 2.9 ms; p99 at most 5.9 ms | Met |
| List page of 50: p95 ≤ 30 ms | 4.6 ms (515 datasets) | assets 4.8 ms (512 assets), ingestion requests 15.8 ms (515 requests) | Met |
| Reads with 16 clients: p95 ≤ 50 ms | worst client 24.2 ms | worst client 26.4 ms | Met |
| Resident memory during the workloads: ≤ 512 MiB | 267 MiB | 426 MiB | Met |
| Startup on an empty, migrated database: ≤ 10 s | 3.5 to 4.4 s | 4.8 to 5.1 s | Met |

The first v2 run of the size workload measured a slower 250 MB upload (0.59 to 1.89 s, the first right after startup) than V1's run earlier the same day; run back to back on the warm machine, both take 0.64 s. The 250 MB ingestion stays close to its budget; the large-file profile (in-process client) measured 2.88 s. Budgets without a V1 equivalent (catalog search, pipeline overhead, DuckDB SQL, lineage, overview) were measured in their milestones and in the carried-over sections above. Performance tests do not run in CI.

### Dependency update (#128, book 9.9)

Every direct dependency was compared with its latest release on 2026-12-16. Updated: embedded Tomcat 11.0.29 to 11.0.30, springdoc-openapi 3.2.1 to 3.3.0, PostgreSQL JDBC driver 42.7.14 to 42.7.15 (both pinned ahead of Spring Boot 4.2.0, known limitation L14), Vite 8.4.4, Vitest 5.1.2, ESLint 10.17.0, typescript-eslint 8.76.0, jsdom 31.3.0, `@vitejs/plugin-react` 6.3.1, `@types/react` 19.3.4, globals 17.15.0. Already current: Spring Boot 4.2.0, DuckDB, snakeyaml-engine, networknt json-schema-validator, FastCSV, React. TypeScript stays on 6.0.3 because typescript-eslint 8.76 supports up to 6.0 (L16). After the update the full backend build and tests, the frontend checks and the browser test pass, and `npm audit` reports 0 vulnerabilities. `.github/dependabot.yml` now proposes grouped updates monthly (L15 closed).

### Interface review (#128, specification 09)

Every page of specification 09's inventory was opened in the running Compose package with data from the browser test and the drills, in the light and the dark theme, and checked with axe-core (WCAG 2.0, 2.1 and 2.2 A and AA rules) on top of the component tests: overview, catalog, asset, version, lineage, new ingestion, ingestion list, request, review, pipeline list, new pipeline, pipeline, run, delivery, audit log, members and administration (17 pages; the login page is covered by the browser test). Result: no violations on any page in either theme, and every page has one `h1` naming it. Changes made from the review:

| Page | Before | After |
|---|---|---|
| Ingestion request | A finished job still showed "Current step: Storing" | "Last step" once the job has finished |
| Run detail | Input versions as raw version IDs | Asset name and version number, linked to the version (from the run's lineage; the ID while the run is unfinished) |
| Version | Format options as stored (`delimiter: ;, comments: hash`) | Named as on the upload form ("Delimiter: Semicolon (;); Comment lines: ...") |
| Version, exports | "No exports yet. Export a version from its page." on the version page itself | "No exports of this version yet." |

### Release requirements (#129, book 10.12)

| Requirement | Evidence |
|---|---|
| Approved scope implemented | Milestones M0 to M6 closed with their issues (#84 to #129); sections M1 to M6 of this report; scope as agreed in the v2 book and `docs/planning/v2-backlog.md` |
| Core lifecycle integration verified | The completion scenario of book 2.9 in a real browser against the Compose package (`frontend/e2e/lifecycle.e2e.ts`, CI job `deployment`), and in-process by `M5AcceptanceTest` |
| Critical tests passing | CI jobs `backend`, `frontend` and `deployment` green on the release pull request; the full backend build and the frontend checks also pass locally at version 2.0.0 (counts below) |
| Security verification completed | Security review above: SEC-01 to SEC-07 over `/api/v2` (`SecurityV2Test`), findings F1 to F3 fixed, `npm audit` clean, backend dependencies updated |
| Performance benchmarks reviewed | Performance run against V1 1.0.0 above: every budget of specification 08 met; large-file runs in `docs/testing/large-file-run.md` |
| Migration path documented and tested | `docs/operations/upgrading-from-v1.md`; `V1DataMigrationTest` and `V1UpgradeStartupTest` in CI; real-data rehearsal in `docs/testing/v2-migration-rehearsal.md` |
| Docker Compose deployment package verified | `deploy/smoke-test.sh` and the failure drills in CI job `deployment` |
| Backup and restoration verified | `deploy/rehearse-backup.sh` in CI job `deployment`; `scripts/backup.sh`, `restore.sh` and `verify-restore.sh` with v2 data |
| Documentation completed | README, `docs/user-guide.md`, `docs/operations/`, `deploy/README.md`, `docs/setup.md`, OpenAPI document `docs/api/openapi-v2.json` |
| Known limitations documented | `docs/known-limitations.md` (per ADR-0015) |
| Release notes prepared | `docs/releases/v2.0.0.md`; `CHANGELOG.md` section 2.0.0 |

Version: Maven `${revision}` and the frontend package are `2.0.0` (ADR-0010). At that version, locally: backend 1,041 tests pass (2 skipped because the run was as `root`, known limitation L17), frontend 196 tests pass.

Release steps after the release pull request merges:

1. Tag the merge commit on `main` as `v2.0.0` (annotated) and push the tag. `release-images.yml` builds and publishes `dataorbit-api`, `dataorbit-web` and `dataorbit-tools` to GitHub Packages with provenance and SBOM.
2. Create the GitHub Release `v2.0.0` from the tag with the text of `docs/releases/v2.0.0.md`.
3. Check that the three image workflows succeeded, then make the three packages public.
4. Close the V2 M6 milestone and mark the issues Done on the V2 board.
