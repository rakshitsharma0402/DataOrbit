# ADR-0014: New design system and application shell in M1, screens per milestone

- Status: Accepted
- Date: 2026-12-12
- Book references: [v2 engineering book](../book/v2/DataOrbit-v2-Engineering-Book.md) sections 8.4, 8.11, 9.3 to 9.9; Appendix A entry 74

## Context

The V1 frontend is a single-workflow React application for one user. v2 adds sign-in, workspaces, a catalog, ingestion, pipelines, lineage and an overview, all of which must look and behave as one product and be accessible (book 8.11).

## Decision

- **M1 builds a new design system and the application shell**: navigation, login, workspace switcher, light and dark themes, keyboard and screen-reader accessibility. The design-system principles and the page inventory are drafted in M0 as part of the backlog.
- **Each later milestone ships the screens for its own capabilities** (catalog in M2, ingestion and quality in M3, pipelines in M4, lineage, export, audit and overview in M5), on the same design system.
- **M6 reviews the whole user experience and accessibility.**
- The frontend stays React with TypeScript and Vite; V1 screens are replaced by v2 screens as their flows move to `/api/v2`.

## Alternatives considered

- **All screens at the end.** Rejected: features would reach users only at the end, and the API would be designed without its main client.
- **Keep extending the V1 frontend.** Rejected: its layout assumes one user and one workflow.

## Consequences

Each milestone's acceptance includes its screens and their accessibility checks, not only its API.

## Verification

Milestone acceptance evidence lists the screens and the accessibility tests (keyboard paths, labelled controls, contrast) for that milestone.
