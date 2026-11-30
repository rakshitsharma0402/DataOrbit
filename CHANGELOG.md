# Changelog

All notable changes to DataOrbit are recorded here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses [Semantic Versioning](https://semver.org/).

## [Unreleased]

**Milestone 1 (Project Foundation) complete** (closed 2026-11-23, evidence re-run 2026-11-30). Clean build of the nine-module backend (66 tests) and the frontend, local startup from the README commands, Flyway baseline recorded in `flyway_schema_history`, and the frontend showing the backend version through CORS. Issues #1–#7, pull requests #8–#14. The evidence is in the GitHub milestone description.

### Added

- Repository documentation: README, CONTRIBUTING, architecture decision records (ADR-0001 to ADR-0005), milestone and backlog plans, issue and pull request templates, and the GitHub Engineering Standard.
- DataOrbit V1 Architecture & Engineering Handbook (first book-style edition, 10 November 2026) as a PDF, with a Markdown edition split into 31 chapters.
- MIT License.
- Development setup guide (`docs/setup.md`) with verified toolchain versions and local PostgreSQL setup.
- ADR-0006: Java 25 as the development baseline, in place of the handbook's proposed Java 21.
- Backend Maven parent project (`io.github.rakshitsharma0402:dataorbit-parent`, version `${revision}` = `0.1.0-SNAPSHOT`) with the nine approved modules. The build enforces JDK 25+, Maven 3.9+ and each module's allowed dependency direction.
- Spring Boot 4.2.0 backend entry point with `GET /api/v1/version`. Startup fails, with a short report naming the setting, unless `server.address` is a literal loopback IP and `dataorbit.frontend-origin` is a loopback http(s) origin.
- PostgreSQL connection and Flyway baseline migration (`V1__baseline.sql`), applied on startup. Startup fails, before any SQL runs, if `DATAORBIT_DB_PASSWORD` is not set; a failed migration or an unreachable database also stops startup. The build bans JPA/Hibernate and jOOQ (ADR-0001).
- Minimal React 19 + TypeScript frontend (Vite 8, Vitest) that shows the backend version, served on `127.0.0.1:5173` only. The backend allows CORS from exactly `dataorbit.frontend-origin` (now `http://127.0.0.1:5173` by default) and rejects other browser origins with 403.
- Continuous integration: GitHub Actions jobs `backend` (Maven build and tests against PostgreSQL 18.6) and `frontend` (type check, lint, tests, production build) on every pull request and push to `main`.
- README getting-started guide (build, run, check and settings), and the GitHub setup runbook updated with the applied `main` and tag rulesets.
- Storage API contracts in `storage-api` (Milestone 2): `StorageReference(provider, objectKey)`, `StorageTier`, request and result records for the seven storage operations, and the `StorageService` port. Constructors reject invalid values (unsafe object keys, malformed SHA-256, negative sizes, a staged object named as its own retained copy). `StagingRequest` carries the upload attempt ID (ADR-0003). A test fails the build if any public storage contract exposes `java.nio.file.Path` or `java.io.File`.
- Local storage adapter, staging (Milestone 2): `LocalStorageService.stage` streams an upload into `staging/{datasetId}/{attemptId}.csv.part`, counts actual bytes against the cap (cap + 1 is rejected without reading further), computes SHA-256 while writing, forces the bytes to disk and renames atomically to the final name without ever overwriting (ADR-0003). Object keys resolve beneath the storage root only, refusing symbolic links and traversal. The user's filename becomes a sanitized `safeFilename` and is never part of a key. `StorageException` reports refusals with a stable `StorageFailure` reason.
- Local storage adapter, reading (Milestone 2): `LocalStorageService.open` returns a closeable, unbuffered stream over a finalized object, with its size taken from the same open file. Read failures arrive as `StorageFailure.READ_FAILED`, so they can never be mistaken for invalid CSV. Missing objects are `OBJECT_NOT_FOUND`; temporary `.part` objects, symbolic links and other providers are refused.
- Local storage adapter, verified copies (Milestone 2): `transfer` copies a staged upload into `{hot,warm,cold}/{datasetId}/{datasetId}.csv` and `quarantine` into `quarantine/{datasetId}/{datasetId}.csv`. Each copy is written to a `.part` file, re-read from disk and checked against the recorded size and SHA-256, then renamed without overwriting; a mismatch is `StorageFailure.CHECKSUM_MISMATCH`. The staged source is never modified or removed, and only a finalized staging object of the same dataset can be copied. An identical existing destination is returned as verified, so a retry after a crash succeeds; a different one is refused and left untouched.
