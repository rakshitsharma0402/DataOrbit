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
