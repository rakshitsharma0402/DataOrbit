# V2 API, error, event and WebSocket conventions

- Status: Accepted for implementation (V2 M0)
- Issue: #88
- Book references: sections 3.7, 3.8, 3.11, 3.12, 6.2 to 6.4, 7.12, 8.5; Appendix A entries 26, 54 and 71
- Builds on: [02 Domain contracts](02-contracts-and-ownership.md), V1 handbook chapter 15 (REST contracts and failure semantics)

Every v2 domain is reached through one REST API, and every change worth showing live is announced through one event format and one WebSocket channel. These conventions are fixed before M1 so that all milestones produce the same shapes and the frontend has a stable contract.

## 1. Base path and versioning

- All v2 endpoints live under **`/api/v2`**.
- Within v2, changes to `/api/v2` are additive: new resources, new optional fields, new error codes. Removing or renaming a field, or changing its meaning, needs an ADR. The v3 contract freeze (book 9.10, v3 M0) decides which parts become permanent.
- **Retiring `/api/v1`.** The V1 endpoints stay served, unchanged, while M1 to M5 are built. In M6, once the V1 migration has been rehearsed and verified (document 07) and the v2 web application covers every V1 flow (upload, execute, status, history, download), the `/api/v1` controllers are removed. `v2.0.0` serves only `/api/v2`; any `/api/v1/**` request gets `410 Gone` with code `API_VERSION_RETIRED`. The two versions are never maintained side by side in a release.

## 2. Resources

### 2.1 Paths

- Plural nouns in kebab case: `/assets`, `/asset-versions`, `/ingestion-requests`.
- **Every workspace resource sits under its workspace**: `/api/v2/workspaces/{workspaceId}/...`. The workspace in the path is the authorization context; a body never chooses a different workspace. Resources outside a workspace are few and fixed:

| Path | Purpose |
|---|---|
| `/api/v2/session` | `POST` log in, `DELETE` log out, `GET` current account, its workspaces and the CSRF token |
| `/api/v2/accounts` | Platform administrators manage accounts |
| `/api/v2/workspaces` | List the caller's workspaces; platform administrators create workspaces |
| `/api/v2/session/password` | `POST` changes the signed-in account's password and ends its sessions |
| `/api/v2/version` | Application version (as V1 `/api/v1/version`) |
| `/api/v2/ws` | WebSocket endpoint (section 6) |
| `/api/v2/openapi.json` | The OpenAPI document (section 7) |

- Workspace members (M1): `GET`/`POST /api/v2/workspaces/{workspaceId}/members`, `POST .../members/{accountId}/role`, `DELETE .../members/{accountId}`; `POST /api/v2/accounts/{accountId}/disable`.
- Examples: `/api/v2/workspaces/{workspaceId}/assets/{assetId}/versions/{versionNumber}`, `/api/v2/workspaces/{workspaceId}/jobs/{jobId}/attempts`, `/api/v2/workspaces/{workspaceId}/pipelines/{pipelineId}/versions`.
- Actions that are not plain CRUD are sub-resources with `POST`: `/jobs/{jobId}/cancel`, `/jobs/{jobId}/review`, `/pipelines/{pipelineId}/runs`, `/ingestion-requests/{requestId}/submit`.
- Byte transfer keeps the V1 shapes: `PUT .../ingestion-requests/{requestId}/content` streams an upload body; `GET .../assets/{assetId}/versions/{n}/content` streams a download with a safe attachment filename.
- Until M3 ingestion, a version can also be uploaded directly: `POST .../assets/{assetId}/versions?format=csv|json|jsonl|parquet` with an `application/octet-stream` body, optional CSV options `delimiter` (`,` `;` `|` `tab`) and `comments` (`none`, `hash`), and an optional `X-Content-SHA256`. It returns `201` with the version and a `Location`; its schema and the change from the previous version are at `GET .../versions/{n}/schema`. A byte upload is not idempotent by key: a repeated request creates another version, so a client checks the version list after a lost response.

### 2.2 Methods and status codes

| Method | Use | Success |
|---|---|---|
| `GET` | Read | `200` |
| `POST` | Create, or run an action | `201` with `Location` for a created resource; `202` when the action started a job (body names the job); `200` for a synchronous action |
| `PUT` | Upload content | `200` with the staged metadata |
| `PATCH` | Partial update, JSON Merge Patch (RFC 7396), with `If-Match` | `200` |
| `DELETE` | Delete, or request deletion | `204`, or `202` for a version or asset deletion (body gives `purgeAfter`) |

Error statuses keep V1's meanings (chapter 15) and add those that accounts and workspaces need:

| Status | Meaning |
|---|---|
| `400` | Malformed request or invalid fields (`fieldErrors` lists them) |
| `401` | Not signed in, or the session expired |
| `403` | Signed in but missing the permission, or the CSRF token is missing or wrong |
| `404` | Not found, **including resources in a workspace the caller is not a member of** (existence is not revealed) |
| `409` | State or ownership conflict, or a stale `If-Match` |
| `410` | Retired API version |
| `428` | `If-Match` missing where required (Precondition Required, RFC 6585) |
| `413` | Upload or declared size over the limit |
| `415` | Unsupported content type |
| `422` | Well-formed but semantically invalid (for example a pipeline definition that fails validation) |
| `429` | Rate limited (login); `Retry-After` header set |
| `500` | Unexpected failure; safe body only |
| `503` | Dependency unavailable |

### 2.3 Representation

- JSON in UTF-8, field names in `camelCase`, enumerations in `UPPER_SNAKE_CASE`, identifiers as UUID strings.
- Instants in RFC 3339 UTC with `Z` (`2026-12-12T10:30:00Z`).
- Sizes as integer bytes in decimal units (V1 rule: 1 MB = 1,000,000 bytes). Field names end in `Bytes`.
- Stored objects are never shown as paths or object keys. Responses show what a user needs (size, SHA-256, tier, format), not where the bytes are.
- Unknown request fields are rejected with `400` (fail fast rather than silently ignore a typo).

### 2.4 Paging, filtering and sorting

- List endpoints are paged with `page` (from 0) and `size` (default 50, maximum 200), as in V1. The response is:

```json
{
  "items": [],
  "page": { "number": 0, "size": 50, "totalItems": 0, "totalPages": 0 }
}
```

- Append-only histories (job events, audit log) also accept `afterSequence` and return `nextSequence`, so a client can follow them without missing or repeating entries when new rows arrive.
- Filters are named query parameters documented per endpoint (`q` for text search on name and description, `tag`, `type`, `owner`, `state`, `createdFrom`, `createdTo`). Unknown parameters are rejected with `400`.
- `sort=field,asc|desc` with a per-endpoint allow-list; every sort ends with the identifier as a tie-breaker so pages are stable.

### 2.5 Idempotency and concurrency

- `POST` requests that create something or start a job accept an **`Idempotency-Key`** header (a client-generated UUID). The server stores the key with the account, the request hash and the response for 24 hours (`platform_idempotency_keys`, owned by `kernel`). A repeat with the same key and body returns the stored response; the same key with a different body returns `409 IDEMPOTENCY_KEY_REUSED`. The web application sends a key on every such request, which turns "the response was lost" into a safe resend (book 8.7, V1 chapter 15 "What if Execute returns no response?").
- The stored response is the status, the `Location` and `Content-Type` headers and the body text, so a replay is byte for byte the first response and carries `Idempotent-Replayed: true`. Server errors (`5xx`) are not stored, so a failed request can be retried with the same key. A key that is not a UUID gets `400 INVALID_REQUEST`. Keys are per account; sign-in (`POST /api/v2/session`) does not take part.
- Duplicate work is also blocked by the domain itself (one active job per subject), so idempotency keys are a convenience, not the only defence.
- `PATCH` requires `If-Match` with the resource's `ETag` (a hash of its row version); a stale value gets `409 STALE_RESOURCE`.

## 3. Authentication, authorization and workspace context

- **Sessions.** `POST /api/v2/session` sets an `HttpOnly`, `SameSite=Strict` session cookie, `Secure` whenever TLS is in front (always in the Compose package). Sessions are server-side rows (`identity_sessions`); the cookie holds only a random token.
- **CSRF.** Every unsafe method (`POST`, `PUT`, `PATCH`, `DELETE`) needs the `X-CSRF-Token` header that matches the session's token, given by `GET /api/v2/session`. Missing or wrong: `403 CSRF_TOKEN_INVALID`.
- **Origin.** As in V1, the API accepts one configured browser origin; other origins get `403`.
- **Login rate limit.** Repeated failures for one username or client get `429 LOGIN_RATE_LIMITED` with `Retry-After`.
- **Authorization.** The web layer resolves the caller and the `{workspaceId}` into a `WorkspaceContext`; each application service checks an explicit permission through `AccessControl` (document 02). Controllers do not check roles themselves.

Permissions and the roles that hold them (M1 defines them; later milestones add their resources):

| Permission | Viewer | Member | Administrator |
|---|:---:|:---:|:---:|
| `workspace.read`, `asset.read`, `pipeline.read`, `job.read`, `lineage.read`, `quality.read` | ✓ | ✓ | ✓ |
| `asset.write`, `ingestion.create`, `pipeline.write`, `pipeline.run`, `export.create`, `job.cancel` | | ✓ | ✓ |
| `asset.delete`, `job.review`, `members.manage`, `workspace.manage`, `audit.read` | | | ✓ |

Platform administrators (an account flag) manage accounts and workspaces and may read the platform-level audit log; they get workspace permissions only through membership.

## 4. Error envelope

The V1 safe envelope (`code`, `message`, `datasetId`) is extended into an RFC 9457 problem document, served as `application/problem+json`:

```json
{
  "type": "urn:dataorbit:error:ASSET_VERSION_NOT_FOUND",
  "title": "Asset version not found",
  "status": 404,
  "detail": "The asset has no version 7.",
  "code": "ASSET_VERSION_NOT_FOUND",
  "correlationId": "1f0c6a0e-6b5c-4c39-9a51-1cb0c1f0f0a2",
  "resource": { "type": "ASSET", "id": "6e0c9db2-39f9-4acd-86d6-3ce521c29af0" },
  "fieldErrors": []
}
```

- `code` is the stable machine-readable value the frontend switches on. `title` is fixed per code; `detail` is a safe, human-readable sentence.
- Never in an error: stack traces, exception class names, SQL, filesystem paths or object keys, secrets, raw data content (V1 rule, kept and tested by the security tests).
- `correlationId` is also the request's log correlation ID, so a user can report it and an operator can find the log lines.
- `fieldErrors` items are `{ "field": "name", "code": "TOO_LONG", "message": "..." }`.

Initial code catalog (each milestone adds its own; codes are never reused for a different meaning):

| Code | Status | From |
|---|---|---|
| `INVALID_REQUEST` | 400 | V1 |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | V1 |
| `UPLOAD_TOO_LARGE` | 413 | V1 |
| `UPLOAD_CONFLICT`, `UPLOAD_INCOMPLETE`, `UPLOAD_RECOVERY_REQUIRED` | 409 | V1 |
| `INGESTION_REQUEST_NOT_FOUND` | 404 | V1 `DATASET_NOT_FOUND` |
| `VERSION_NOT_DOWNLOADABLE` | 409 | V1 `DATASET_NOT_DOWNLOADABLE` |
| `JOB_CONFLICT` | 409 | V1 `PROCESSING_CONFLICT` |
| `STORED_OBJECT_CHANGED` | 409 | New in M5 (#120, downloads verify the object first), closes V1 limitation L13 |
| `INTERNAL_ERROR` | 500 | V1 |
| `SERVICE_UNAVAILABLE` | 503 | V1 |
| `UNAUTHENTICATED`, `SESSION_EXPIRED`, `INVALID_CREDENTIALS` | 401 | M1 |
| `FORBIDDEN`, `CSRF_TOKEN_INVALID` | 403 | M1 |
| `LOGIN_RATE_LIMITED` | 429 | M1 |
| `WORKSPACE_NOT_FOUND`, `ACCOUNT_NOT_FOUND`, `MEMBERSHIP_NOT_FOUND` | 404 | M1 |
| `METHOD_NOT_ALLOWED` | 405 | M1 |
| `RESOURCE_NOT_FOUND` | 404 | M1 (a path under `/api/v2` that no endpoint serves) |
| `USERNAME_TAKEN`, `WORKSPACE_SLUG_TAKEN`, `MEMBERSHIP_EXISTS`, `LAST_ADMINISTRATOR` | 409 | M1 |
| `IDEMPOTENCY_KEY_REUSED`, `STALE_RESOURCE` | 409 | M1 |
| `PRECONDITION_REQUIRED` | 428 | M1 |
| `EXPORT_NOT_FOUND` | 404 | M5 |
| `EXPORT_NOT_DOWNLOADABLE` | 409 | M5 (an export that has not completed, or whose version was deleted) |
| `API_VERSION_RETIRED` | 410 | M6 |
| `ASSET_NOT_FOUND`, `ASSET_VERSION_NOT_FOUND` | 404 | M2 |
| `ASSET_NAME_TAKEN` | 409 | M2 |
| `VERSION_IN_USE` | 409 | M2 (deletion refused by a `DeletionGuard`) |
| `FORMAT_NOT_SUPPORTED` | 400 | M2 (a format other than `csv`, `json`, `jsonl`, `parquet`) |
| `CONTENT_TOO_LARGE` | 413 | M2 |
| `CONTENT_INVALID` | 422 | M2 (the body also lists bounded `issues` with code, severity, message and line, and `issuesTruncated`) |
| `CONTENT_CHECKSUM_MISMATCH` | 422 | M2 (the stored bytes do not match `X-Content-SHA256`) |
| `JOB_NOT_FOUND` | 404 | M3 |
| `JOB_ALREADY_FINISHED`, `JOB_NOT_REVIEWABLE` | 409 | M3 |
| `INGESTION_ALREADY_FINISHED` | 409 | M3 (the ingestion request already has an outcome) |
| `TASK_NOT_FOUND` | 404 | M3 (maintenance task) |
| `TASK_NOT_REVIEWABLE` | 409 | M3 (the task is not `BLOCKED`, or its evidence is still uncertain) |
| `QUALITY_PROFILE_NOT_FOUND` | 404 | M3 (the version was not profiled, for example a version uploaded outside ingestion) |
| `PIPELINE_NOT_FOUND` | 404 | M4 |
| `PIPELINE_DEFINITION_INVALID` | 422 | M4 (`fieldErrors` carry the JSON pointer of each problem) |
| `PIPELINE_RUN_NOT_FOUND` | 404 | M4 |
| `PIPELINE_PARAMETERS_INVALID` | 400 | M4 (`fieldErrors` point to `/parameters/<name>`: `PARAMETER_REQUIRED`, `PARAMETER_UNKNOWN`, `PARAMETER_TYPE`, `PARAMETER_TOO_LONG`) |
| `PIPELINE_PLAN_INVALID` | 422 | M4 (an input or output cannot be resolved, or a column is unknown; `fieldErrors` point into the definition) |

The V1 codes keep working on `/api/v1` until it is retired; renamed codes appear only on `/api/v2`.

## 5. Domain events

### 5.1 Naming

`<domain>.<entity>.<past-tense-verb>`, lower case with kebab-case words: `catalog.asset-version.registered`, `execution.job.succeeded`, `identity.membership.role-changed`. The domain prefix is the owning module (document 02 lists every event per domain). An event names a fact that already happened; commands are never events.

### 5.2 Envelope

```json
{
  "eventId": "0b9f6c1e-3f7d-4b0a-8f9e-2f0d6a1c7e55",
  "type": "execution.job.succeeded",
  "schemaVersion": 1,
  "sequence": 18342,
  "occurredAt": "2026-12-12T10:30:00Z",
  "workspaceId": "6e0c9db2-39f9-4acd-86d6-3ce521c29af0",
  "actor": { "type": "ACCOUNT", "id": "..." },
  "correlationId": "1f0c6a0e-6b5c-4c39-9a51-1cb0c1f0f0a2",
  "subject": { "type": "JOB", "id": "..." },
  "data": { "kind": "INGESTION", "attempt": 1 }
}
```

- `actor.type` is `ACCOUNT` or `SYSTEM` (schedules, recovery, maintenance).
- `data` is a small, safe object of at most 16 KiB: identifiers, states, counts, sizes, checksums. Never raw data content, paths, object keys or secrets.
- `schemaVersion` changes only on a breaking change to `data`; consumers ignore unknown fields.

### 5.3 Delivery

| Kind | Mechanism | Guarantee |
|---|---|---|
| Durable events (every event that records a state change) | Written to `platform_outbox` in the same transaction as the change; after commit, the relay delivers to in-process listeners and the WebSocket | At least once to in-process listeners, in `sequence` order; listeners are idempotent on `eventId` |
| Progress notifications (`execution.job.progressed`) | Published in memory to the WebSocket only, not stored | Best effort; losing one changes nothing |

No external message broker in v2 (book 3.7). The relay runs in the application, polls the outbox for unpublished rows in `sequence` order, and marks a row published only after every listener has handled it. Published rows are kept for 7 days for diagnosis, then removed by a maintenance job; the facts themselves are in the owners' tables.

## 6. WebSocket

- **Endpoint:** `GET /api/v2/ws` upgraded to WebSocket, plain JSON text messages (no STOMP or other sub-protocol).
- **Authentication:** the same session cookie as REST, plus the origin check, at the handshake. An unauthenticated handshake is refused with `401` before upgrade.
- **Subscription:** the client sends `{"type": "subscribe", "workspaceId": "...", "topics": ["jobs", "ingestion", "assets", "pipelines", "members"]}`. The server checks `workspace.read` (and the topic's read permission) and answers `{"type": "subscribed", ...}` or `{"type": "error", "code": "FORBIDDEN"}`. Membership changes and logout end affected subscriptions (close code `4403` or `4401`).
- **Topics** carry the events of one domain each: `jobs` (`execution.*`), `ingestion` (`ingestion.*`), `assets` (`catalog.*`), `pipelines` (`pipelines.*`) and `members` (`identity.*` events of the workspace, such as `identity.membership.added`). A repeated `subscribe` for a workspace replaces its topics; `{"type": "unsubscribe", "workspaceId": "..."}` ends it. Unknown topics or malformed messages get `{"type": "error", "code": "INVALID_REQUEST"}` without closing the connection. Client messages are at most 8 KiB, and one connection holds at most 20 workspace subscriptions.
- **Access at send time.** `workspace.read` is checked again before each event is sent, so an event of a workspace the account can no longer read never reaches it (the connection closes with `4403`). Session checks on a connection (each ping, and on `identity.session.ended`) do not count as activity, so an open tab does not keep an idle session alive.
- **Server messages:** `{"type": "event", "event": <envelope>}` for durable events of subscribed topics, and `{"type": "progress", "workspaceId": "...", "jobId": "...", "step": "STORING", "percent": 42}` for progress, sent to sockets subscribed to `jobs` or `ingestion` of the job's workspace (access re-checked at most every 5 seconds per socket). The server sends a `ping` every 25 seconds; the client answers `pong`.
- **Notifications only.** REST is the source of truth (book 3.12). A message may be missed; after any reconnect the client re-fetches the state it shows through REST, then applies newer events by `sequence`, ignoring any event whose `sequence` is not newer than what it already has. There is no server-side replay.
- **Percentages are real.** `percent` is sent only when the handler can measure it (bytes processed of a known size); otherwise only `step` is sent. The UI never invents a percentage (V1 rule).
- **Reconnection:** the client reconnects with exponential backoff from 1 s up to 30 s and shows a "live updates paused" indicator while disconnected.

## 7. OpenAPI

- The OpenAPI 3.1 document is **generated from the code** (controller annotations and DTO records) and served at `/api/v2/openapi.json`. The generator library is proposed and agreed in M1 before it is added, as the working agreement requires for any new dependency.
- The generated document is committed at `docs/api/openapi-v2.json`. A backend test generates the document and compares it with the committed file; any difference fails `mvn verify`, and so CI. An API change is therefore always visible in the pull request that makes it.
- Every endpoint documents its success and error responses with their `code` values, its permission, and its paging and filter parameters. In the code, each endpoint carries `@ApiContract` (permission, success status, its own error codes); the generator adds the codes every endpoint of its kind can answer (no session, origin, CSRF, idempotency). In the document, the permission is `x-permission` (`platform.admin` for platform administrator endpoints), each error status lists its codes in `x-error-codes`, and errors share the `Problem` schema. Operation IDs are `<resource><Method>`, for example `workspaceAddMember`.
- Regenerate the committed file after an intended change with `mvn -f backend/pom.xml -pl dataorbit-app -am verify -Dtest=OpenApiDocumentTest -Dsurefire.failIfNoSpecifiedTests=false -Dopenapi.write=true`.
- The frontend's API types are generated from the committed document, so the frontend cannot drift from the backend unnoticed.

## 8. Verification

- M1: contract tests for the error envelope (no stack trace, path or secret in any error), CSRF and origin rejection, `401` versus `404` for other workspaces, idempotent replay, and the OpenAPI comparison test in CI.
- M1: WebSocket tests for handshake authentication, subscription authorization, reconnect-and-refetch, and that a forbidden workspace's events never reach a client.
- Each later milestone adds contract tests for its endpoints and events (book 8.5).
