# ADR-0009: Embedded DuckDB for pipeline SQL; PostgreSQL for metadata

- Status: Accepted
- Date: 2026-12-12
- Book references: [v2 engineering book](../book/v2/DataOrbit-v2-Engineering-Book.md) sections 3.9, 5.8; Appendix A entry 69

## Context

v2 pipelines need SQL transformations over data files (CSV, JSON, JSONL, Parquet) of up to hundreds of megabytes on a single host. PostgreSQL already holds metadata and operational state, and those transactional workloads must not be disturbed by analytical queries (book 5.17).

## Decision

- Pipeline SQL runs on **DuckDB embedded in the backend process**, isolated in the `processing` module behind a `TransformationEngine` contract. DuckDB is also used for Parquet and large-file work.
- **PostgreSQL remains the metadata and operational store**; it never runs pipeline SQL and never holds dataset contents.
- DuckDB runs with external access disabled and its configuration locked, a memory limit, and spill files under the storage root. Statements are restricted to a single `SELECT` over the node's inputs (specification 06, section 4).

## Alternatives considered

- **Run pipeline SQL in PostgreSQL** by loading data into tables: doubles storage, mixes analytical load with the operational database, and is slow to load large files.
- **Apache Spark** for SQL: a cluster-scale engine and operational burden for single-host workloads; planned in v3 as an optional adapter.
- **SQLite**: row-oriented and without native Parquet support.

## Consequences

- A native library is added to the backend; it must support the build platforms (macOS on Apple silicon, Linux amd64 and arm64) and is proposed with its exact version in M4.
- DuckDB memory is outside the Java heap; the performance budgets of specification 08 include resident memory for pipeline runs.

## Verification

M4 tests run SQL nodes on all four formats, prove that file and network access is refused, and measure the provisional DuckDB budget of specification 08.
