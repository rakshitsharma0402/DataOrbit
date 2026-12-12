# ADR-0011: `/api/v2` replaces `/api/v1` after a verified migration

- Status: Accepted
- Date: 2026-12-12
- Book references: [v2 engineering book](../book/v2/DataOrbit-v2-Engineering-Book.md) sections 3.8, 10.10; Appendix A entry 71
- Specifications: [05 API conventions](../design/v2/05-api-conventions.md), [07 V1 migration](../design/v2/07-v1-migration.md)

## Context

v2 adds accounts, workspaces, assets and versions, so most V1 resources change shape (datasets become ingestion requests and asset versions, errors gain workspace and correlation context). Keeping both APIs alive would double the contract surface and its tests.

## Decision

- All v2 endpoints live under **`/api/v2`**, with the conventions of specification 05.
- `/api/v1` keeps working, unchanged, on V1 data while M1 to M5 are built.
- In M6, after the V1 migration rehearsal passes and the v2 web application covers every V1 flow, the `/api/v1` controllers are removed. `v2.0.0` serves only `/api/v2`; `/api/v1/**` returns `410 API_VERSION_RETIRED`.
- Both versions are never maintained side by side in a release.

## Alternatives considered

- **Keep `/api/v1` as a compatibility layer in v2.** Rejected: V1 has a single user and the web application as its only client, so the cost of a permanent adapter buys nothing.
- **Evolve `/api/v1` in place.** Rejected: the changes are breaking; a new version makes the break explicit.

## Consequences

Any script written against `/api/v1` must move to `/api/v2` when upgrading to `v2.0.0`; the migration guide says so.

## Verification

M6 tests check that `/api/v1/**` returns `410` and that the committed OpenAPI document lists only `/api/v2`.
