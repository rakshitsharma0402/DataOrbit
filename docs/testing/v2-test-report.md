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
