# ADR-0017: v2 module layout and table ownership

- Status: Accepted
- Date: 2026-12-12
- Book references: [v2 engineering book](../book/v2/DataOrbit-v2-Engineering-Book.md) sections 3.4, 3.10, 4.14, 9.3
- Specifications: [01 Module map](../design/v2/01-module-map.md), [02 Domain contracts and database ownership](../design/v2/02-contracts-and-ownership.md)

## Context

V1 has nine Maven modules with an enforced, acyclic dependency graph, and all JDBC adapters in `dataorbit-app`. The v2 book replaces this with domain-oriented modules that each own their persistence (book 3.4, 3.10) and leaves the physical arrangement to M0. The nine-module rule is a V1 architecture invariant, so changing it is recorded here.

## Decision

- v2 has twenty Maven modules: six kept from V1 (`configuration`, `storage-api`, `storage-local`, `classification`, `ingestion`, `dataorbit-app`), fourteen new, and three V1 modules (`validation`, `status`, `workflow`) replaced. Specification 01 lists each module, its domain, its contracts and its allow-list.
- The dependency graph stays acyclic and enforced by the `enforce-module-direction` Maven Enforcer rule in every module, as in V1. Lower modules reach higher ones only through ports defined in `kernel` or `execution` (`AccessControl`, `DeletionGuard`, `JobHandler`, `TaskHandler`).
- Only `api` packages cross module boundaries; an architecture test enforces it from M1.
- Every table has one owning domain, named by its table prefix; each module keeps its migrations and JDBC adapters. One PostgreSQL schema and one Flyway history are kept. Cross-domain reads go through query services, projections or ports (specification 02).
- `dataorbit-app` keeps assembling only; controllers move to a `web` module.
- The V1 invariants that are not about module count stay: `StorageReference` instead of paths, no transaction across file I/O, fenced claims, no safety inferred from time, streaming everywhere.

## Alternatives considered

- **Keep nine modules and add packages.** Rejected: the build could no longer enforce domain boundaries.
- **One PostgreSQL schema per domain.** Rejected: complicates the throwaway-schema tests and Flyway history for little gain over prefixes plus an architecture test.
- **Events for every cross-domain interaction.** Rejected: many reads need an immediate, consistent answer (book 3.7).

## Consequences

- More modules to build and wire, in exchange for boundaries the build checks.
- The storage API's operation set grows in M2; that change gets its own ADR before `StorageApiBoundaryTest` is updated.

## Verification

The M1 build enforces the allow-lists and the architecture test; `mvn -f backend/pom.xml dependency:tree` shows the graph of specification 01.
