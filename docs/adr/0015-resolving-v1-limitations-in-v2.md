# ADR-0015: How v2 resolves the V1 known limitations

- Status: Accepted
- Date: 2026-12-12
- Book references: [v2 engineering book](../book/v2/DataOrbit-v2-Engineering-Book.md) section 2.9 ("Closing v1 limitations"); Appendix A entry 75
- V1 limitations: [docs/known-limitations.md](../known-limitations.md)

## Context

V1 shipped with seventeen documented, accepted limitations (L1 to L17). v2 should close those that matter for a multi-user platform and state plainly which remain.

## Decision

| V1 limitation | v2 outcome |
|---|---|
| L1 No authentication | Local accounts, sessions, CSRF protection, login rate limiting, workspace roles (M1); TLS proxy (ADR-0013) |
| L2 One backend per database | Kept by design: single-host modular monolith with the runtime ownership lock (ADR-0002) |
| L3 Local storage only | Storage provider contract kept; S3-compatible provider in v3 |
| L4 Windows not verified | Kept; the Compose package runs wherever Docker runs |
| L5 Size and content limits | Kept as settings; reviewed against the performance budgets (specification 08) |
| L6 Strict comma-only CSV | CSV dialects: `;`, `\|` and tab delimiters, leading `#` comment lines, optional byte order mark (M2) |
| L7 Sanitized download filename | Kept |
| L8 No progress percentage | Live progress with a measured percentage over WebSocket (M3) |
| L9 Backup needs the backend stopped | Backup scripts extended to v2 data (M6); online backup in v3 |
| L10, L11 No resolution actions | Confirmed review actions for stuck uploads, jobs and maintenance tasks (M3) |
| L12 Cleanup on an interval, 7-day quarantine | Kept; deletion of stored versions with a retention window is added (M2) |
| L13 Generic error for changed objects | Specific error code `STORED_OBJECT_CHANGED` (M6) |
| L14 Tomcat pin | Removed when Spring Boot manages a fixed version (M6 dependency upkeep) |
| L15 Dependabot off | Dependency alerts and update process in place (M6) |
| L16 TypeScript 6.0.x | Revisited in M6 dependency upkeep |
| L17 Permission tests skipped as root | Kept; CI and developer machines run them |

## Alternatives considered

Closing every limitation in v2 was rejected for those whose fix belongs to v3 scope (S3 storage, online backup) or is a design choice rather than a defect (L2, L7).

## Consequences

`docs/known-limitations.md` is rewritten for v2 in M6: closed entries removed, kept ones restated, new v2 limitations added.

## Verification

Each closing milestone's issues reference the limitation they close; the M6 known-limitations document is checked against this table.
