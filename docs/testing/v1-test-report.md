# DataOrbit V1 test report

Milestone 7 acceptance evidence (handbook chapter 22): what was tested, how, and the results, for the V1 release candidate. Recorded on 2026-12-05 against `main` at `fb4350e` (version 0.1.0 code, the same code released as 1.0.0 apart from the version number).

## Summary

| Area | Result |
|---|---|
| Backend suites | 761 tests in 9 modules, 0 failures, 0 errors (2 skipped only when run as `root`, see below) |
| Frontend suites | 53 tests in 11 files; typecheck, lint and production build clean |
| Verification catalog (ch. 25) | All 30 IDs covered: 29 by automated tests, OPS-01 by a scripted rehearsal ([matrix](verification-matrix.md)) |
| Drill cards (ch. 29) | All 12 covered end to end ([matrix](verification-matrix.md)) |
| Maximum size | 250,000,000 bytes uploaded, executed and downloaded under a 128 MiB heap, SHA-256 exact; peak heap 71.8 MiB ([run](large-file-run.md)) |
| Backup and restore (OPS-01) | Rehearsed: database and bytes agree after restore; restored backend serves downloads ([runbook](../operations/backup-and-restore.md)) |
| Security review (ch. 17) | 7 end-to-end checks pass; 2 dependency findings fixed, 1 accepted ([review](security-review.md)) |
| Setup from scratch | Every command in `docs/setup.md` and the README verified on a fresh PostgreSQL server and a fresh clone (below) |
| Critical safety findings open | None |
| Known limitations | 17, none safety-critical ([list](../known-limitations.md)) |

## Suites

Run with `mvn -f backend/pom.xml verify` and the frontend checks, on a fresh clone, against a fresh PostgreSQL 16.15 server with password authentication (`scram-sha-256`), OpenJDK 25.0.5, Maven 3.9.11, Node 22.23.5 (CI uses Node 24 and PostgreSQL 18.6, and passed on the same commit). Full backend run: 80 s.

| Module | Tests | Notable suites |
|---|---|---|
| storage-api | 89 | contract value checks, the seven-operation boundary |
| configuration | 60 | startup settings, loopback-only rules |
| classification | 37 | CLS-01, CLS-02 boundaries |
| validation | 165 | `CsvConformanceTest` 62 (CSV-ENC-01 to CSV-DIA-10), `BoundedMemoryTest` 8 (up to 250 MB under `-Xmx64m`) |
| storage-local | 163 | `StorageFailureInjectionTest` 62, STO-01 to STO-04, traversal and symlink rejection |
| status | 18 | state model |
| ingestion | 16 | UPL-03 |
| workflow | 26 | processing, retry, maintenance (MNT-01, MNT-02) |
| dataorbit-app | 187 | end to end on PostgreSQL: uploads, Execute, `ReconciliationEndToEndTest` 12, `DrillCardsEndToEndTest` 5, `SecurityEndToEndTest` 7, DB-01, DB-02, API-01, API-02, CLS-03, ownership |
| **Backend total** | **761** | 0 failures, 0 errors |
| frontend | 53 | API client, upload progress, polling hook, UI-01, pipeline view, tables |

The two skipped tests (`StoragePropertiesTest`, `LocalStorageServiceInspectTest`) check unreadable files; they skip themselves when run as `root`, which ignores file permissions. They run and pass in CI and on a developer machine.

The large-file test is opt-in and not counted above: `mvn -f backend/pom.xml -P large-file verify`.

## Verification matrix

[`verification-matrix.md`](verification-matrix.md) maps each of the 30 chapter 25 test IDs and each of the 12 chapter 29 drill cards to the tests that demonstrate it, and the chapter 17 threats to the security review. Every row has at least one automated test except OPS-01, which is a scripted rehearsal by design.

## Maximum-size measurements

From [`large-file-run.md`](large-file-run.md): a generated valid CSV of exactly 250,000,000 bytes (the configured maximum) through upload, Execute (validated, classified COLD, verified copy) and download, with the application and the test client in one JVM capped at 128 MiB.

| Measure | Value |
|---|---|
| Peak heap used | 71.8 MiB of 128 MiB |
| Upload / Execute / download | 1.5 s / 2.7 s / 0.7 s (4.9 s total) |
| Integrity | Size and SHA-256 equal at upload, storage and download |

Validation alone was also shown bounded for 250 MB valid and pathological inputs under 64 MiB in every build (`BoundedMemoryTest`, Milestone 3).

## OPS-01 rehearsal

From [`backup-and-restore.md`](../operations/backup-and-restore.md): with HOT and WARM stored files, a quarantined file and a staged-only file,

- the backup refused while the backend ran, and succeeded once it was stopped;
- the restore refused a non-empty storage root and a database that already had tables;
- the restore into a new database and root verified 3 of 3 retained objects (size and SHA-256);
- the restored backend started; both stored files downloaded with their original SHA-256; the quarantined file was refused (409);
- a byte changed in a restored object was detected by `verify-restore.sh`.

It was repeated during the setup check below on the fresh server (1 of 1 retained object verified).

## Security review

From [`security-review.md`](security-review.md):

- Traversal and symlink escape are rejected for filenames, URL path segments and storage trees, through the HTTP API.
- Cross-origin `POST` and `PUT` get 403 and change nothing.
- Error bodies carry only stable codes and safe messages; logs contain no CSV content and no database password.
- Findings: development-only npm advisories (fixed in the lockfile), Tomcat 11.0.27 advisories (fixed by pinning 11.0.29), a generic 500 for a tampered retained object (accepted, limitation L13).

## Setup guide check

The guide was followed from scratch on 2026-12-05 in a clean Linux container: a new PostgreSQL 16 server (port 5433, `scram-sha-256` for every role) and a fresh `git clone` of `main`.

| Step | Command (as documented) | Result |
|---|---|---|
| Role and databases | `CREATE ROLE dataorbit ...`, `CREATE DATABASE dataorbit ...`, `CREATE DATABASE dataorbit_test ...` | Created |
| Password | `\password dataorbit` (done non-interactively with `ALTER ROLE ... PASSWORD`) | A wrong password is refused; the right one connects |
| Connection check | `psql -h 127.0.0.1 -U dataorbit -d dataorbit -c 'select current_user, current_database();'` | `dataorbit / dataorbit` |
| Backend build and tests | `mvn -f backend/pom.xml verify` (with `DATAORBIT_TEST_DB_URL` for port 5433) | 761 tests pass |
| Storage root | `mkdir -p` and `export DATAORBIT_STORAGE_ROOT=...` | Accepted at startup |
| Start backend | `java -jar backend/dataorbit-app/target/dataorbit-app-0.1.0.jar` (with `--spring.datasource.url` for port 5433) | `/api/v1/version` returns `{"name":"DataOrbit","version":"0.1.0"}` |
| Frontend | `npm --prefix frontend ci`, `run typecheck`, `run lint`, `test`, `run build`, `run dev` | All pass; dev server on `http://127.0.0.1:5173`; CORS allows it |
| Smoke run | Upload, Execute, download through the API | `COMPLETED`; download SHA-256 equals the upload |
| Backup and restore | `scripts/backup.sh`, then `scripts/restore.sh` into a new database and root | 1 of 1 retained object verified |

Not verifiable in that environment: the Homebrew and macOS-specific commands (`brew services`, `/usr/libexec/java_home`). They were verified on macOS when Milestone 1 closed and are used daily on the maintainer's Mac. The guide now also has a short Linux section and notes how to use a server on another port.

## Release readiness

No critical safety finding is open. The acceptance evidence for Milestone 7 is this report, the startup and restore procedures (README, `docs/setup.md`, `docs/operations/backup-and-restore.md`) and the [known limitations](../known-limitations.md). With this evidence accepted, the release is tagged `v1.0.0`, the first published release; versions 0.1.0 and 0.9.0 were not tagged (ADR-0005 amendment).
