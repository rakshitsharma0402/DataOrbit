# DataOrbit

An intelligent CSV data-management and tiered-storage system. DataOrbit V1 accepts analytical CSV files in a browser, validates them strictly, classifies valid datasets into simulated **HOT / WARM / COLD** storage tiers by exact byte size, quarantines invalid files for seven days, and keeps an auditable history of everything that happened.

> **Status:** V1 is complete and released as [`v1.0.0`](https://github.com/rakshitsharma0402/DataOrbit/releases/tag/v1.0.0). V2, the core data platform, is in its last milestone (M6): `/api/v1` and the V1 screens have been retired on `main`, so the V1 API and screen instructions below describe `v1.0.0` only. This README is rewritten for v2 before `v2.0.0`. See the [v2 engineering book](docs/book/v2/DataOrbit-v2-Engineering-Book.md) and the [v2 test report](docs/testing/v2-test-report.md).

## What V1 delivers

- **Three-phase upload:** initialize a dataset (UUID), stream the bytes (size and SHA-256 recorded), then execute processing deliberately.
- **Strict CSV validation:** UTF-8, comma-separated, strict quoting, ten stable diagnostic codes, bounded memory.
- **Deterministic placement:** HOT up to 10,000,000 bytes, WARM up to 100,000,000, COLD above; the policy used is recorded with every decision.
- **Safe retention:** copy, verify checksum, commit to PostgreSQL, and only then clean up staging.
- **Recovery first:** interrupted uploads and jobs are reconciled from evidence, never guessed.
- **Browser UI:** real upload progress, a fixed processing diagram, dataset inventory, history and download.

Out of scope for V1: authentication, cloud storage, background workers, ML-based placement, resumable uploads, user-initiated deletion. See the handbook for the full list.

## Architecture at a glance

One Spring Boot backend (a modular monolith of nine Maven modules), one React app, PostgreSQL for lifecycle state, and the local filesystem for file bytes.

| Module | Responsibility |
|---|---|
| `dataorbit-app` | Entry point, REST adapters, wiring, concrete database adapters |
| `workflow` | Processing sequence, jobs, retry and recovery decisions |
| `ingestion` | Initialize and upload, attempt claims, verified STAGED metadata |
| `validation` | Strict streaming CSV interpretation and issue reporting |
| `classification` | Pure size-to-tier decision |
| `storage-api` | Storage contracts (`StorageReference`, `StorageTier`, `StorageService`) |
| `storage-local` | Safe local-disk adapter with checksum-verified copies |
| `status` | Operational persistence contracts, jobs, events, tasks, read-only status |
| `configuration` | Validated startup settings and immutable policy revisions |

**Stack:** Java 25 ([ADR-0006](docs/adr/0006-java-25-baseline.md)), Spring Boot, Maven, PostgreSQL, Flyway, React, TypeScript, React Flow.

## Repository layout

```text
DataOrbit/
├── backend/          Maven parent project and the nine modules
├── frontend/         React + TypeScript application
├── experiments/      Throwaway investigations (e.g. CSV parser conformance)
├── docs/
│   ├── book/         Architecture & Engineering Handbook (PDF + Markdown chapters)
│   ├── adr/          Architecture decision records
│   ├── planning/     Milestones, issue backlog, GitHub setup
│   ├── engineering/  GitHub Engineering Standard
│   ├── operations/   Runbooks (backup and restore)
│   └── testing/      Verification matrix and recorded test runs
├── scripts/          Repository automation, backup and restore
└── .github/          Issue and pull request templates, workflows
```

## Roadmap

| # | Milestone | Status | Releases |
|---|---|---|---|
| 1 | Project Foundation | Done | |
| 2 | Storage Foundation | Done | |
| 3 | CSV Validation & Classification | Done | |
| 4 | Ingestion & Persistence | Done | |
| 5 | Workflow, Status & Recovery | Done | |
| 6 | React Frontend | Done | version 0.1.0 (not tagged) |
| 7 | Integration Testing & V1 Hardening | Done | version 0.9.0 (release candidate, not tagged), `v1.0.0` |

Details and acceptance evidence: [`docs/planning/milestones.md`](docs/planning/milestones.md).

### V2 (planned)

V2 turns DataOrbit into a core data platform: workspaces with login, an asset catalog, CSV/JSON/JSONL/Parquet, ingestion with data quality, code-defined pipelines with SQL on DuckDB, lineage and delivery, packaged with Docker Compose. Only `v2.0.0` will be tagged. V3 is the final planned major version.

| # | Milestone | Status |
|---|---|---|
| M0 | Product and Technical Foundations | Done |
| M1 | Platform Kernel and Workspaces | Done |
| M2 | Asset Catalog, Storage and Formats | Done |
| M3 | Unified Ingestion and Data Quality | Planned |
| M4 | Pipelines and Batch Execution | Planned |
| M5 | Lineage, Delivery and Audit | Planned |
| M6 | Hardening, Migration and v2.0.0 | Planned |

Scope, architecture and milestone details: [`docs/book/v2/`](docs/book/v2/). Work is tracked in the GitHub milestones prefixed "V2".

## Getting started

DataOrbit runs entirely on your own machine: a Spring Boot backend on `127.0.0.1:8080`, a React frontend on `127.0.0.1:5173` and a local PostgreSQL database. Nothing listens on your network.

### 1. Prepare your machine (once)

Follow [`docs/setup.md`](docs/setup.md):

- Install JDK 25, Maven 3.9+, Node.js 22.12+ (24 recommended), PostgreSQL and Git.
- Create the `dataorbit` role and the `dataorbit` and `dataorbit_test` databases.
- Export the database password in your shell (never commit it).
- Create a folder for stored files and export its absolute path. DataOrbit never creates this folder, so it must exist before the first start.

```bash
export DATAORBIT_DB_PASSWORD='<your password>'
mkdir -p "$HOME/dataorbit-storage"
export DATAORBIT_STORAGE_ROOT="$HOME/dataorbit-storage"
```

You can keep these two settings in a git-ignored `config/application.yml` instead; see "Local settings file" in [`docs/setup.md`](docs/setup.md).

### 2. Build and test the backend

From the repository root:

```bash
mvn -f backend/pom.xml verify
```

This builds all modules (the nine V1 modules and the V2 modules being built beside them), checks the module dependency rules and runs the backend tests against `dataorbit_test`. It produces the executable jar.

To also run the opt-in large-file check (a 250 MB upload, Execute and download in a JVM capped at 128 MiB of heap, about 500 MB of free disk in the temporary directory, about a minute), add the `large-file` profile: `mvn -f backend/pom.xml -P large-file verify`. Its heap and timings are written to `backend/dataorbit-app/target/large-file-report.txt`.

### 3. Start the backend

```bash
java -jar backend/dataorbit-app/target/dataorbit-app-2.0.0-SNAPSHOT.jar
```

On startup the backend checks its settings, then Flyway applies any pending database migrations. If a setting is missing or invalid (for example `DATAORBIT_DB_PASSWORD`), it stops with a short "APPLICATION FAILED TO START" report naming the setting.

Only one backend may run per database ([ADR-0002](docs/adr/0002-exclusive-runtime-ownership-via-advisory-lock.md)). After migrating, the backend takes a PostgreSQL advisory lock and logs `DataOrbit run <id> owns database 'dataorbit'`. A second backend on the same database stops with "Another DataOrbit backend already owns database 'dataorbit'". If a running backend loses that lock (for example, its database session is terminated), it logs the loss and shuts down. Check that it is up:

```bash
curl http://127.0.0.1:8080/api/v1/version
```

It answers `{"name":"DataOrbit","version":"1.0.0"}`. To see the applied migrations:

```bash
psql -h 127.0.0.1 -U dataorbit -d dataorbit -c 'select version, description, success from flyway_schema_history;'
```

To upload a CSV, reserve a dataset, then stream the file as the raw request body (`text/csv`, no form encoding):

```bash
curl -s -X POST http://127.0.0.1:8080/api/v1/uploads/initialize \
  -H 'Content-Type: application/json' \
  -d '{"originalFilename":"sales.csv","declaredSizeBytes":'"$(wc -c < sales.csv)"'}'
# {"datasetId":"6e0c9db2-…"}

curl -s -X PUT http://127.0.0.1:8080/api/v1/uploads/6e0c9db2-…/content \
  -H 'Content-Type: text/csv' --data-binary @sales.csv
# {"datasetId":"6e0c9db2-…","safeFilename":"sales.csv","sizeBytes":…,"sha256Checksum":"…"}
```

The upload succeeds only once the bytes are staged and recorded in PostgreSQL. A second upload for the same dataset gets `409`, and a file over `dataorbit.upload.max-bytes` gets `413` with nothing stored. Errors are JSON: `{"code":"…","message":"…","datasetId":"…"}`. If a client sends much more than the maximum (over about 2 MB beyond it), the server may close the connection before the client reads the `413`. The dataset is still left ready for a new upload.

To process the staged file, call Execute. It runs synchronously and answers with the job's final state:

```bash
curl -s -X POST http://127.0.0.1:8080/api/v1/datasets/6e0c9db2-…/execute
# {"jobId":"9e2c2c96-…","datasetId":"6e0c9db2-…","state":"COMPLETED"}
```

A valid file is copied to its tier (`hot/`, `warm/` or `cold/` under the storage root) and the dataset becomes `STORED`. An invalid file is copied to `quarantine/` and the dataset becomes `QUARANTINED` for seven days. Either way the job is `COMPLETED`. `FAILED` means an operational problem, such as an unreadable file; the staged file is kept. The staged copy is removed from `staging/` by background maintenance shortly after, once the copy in its tier or in quarantine has been checked. A quarantined file is removed seven days after it was quarantined, and the dataset then shows `EXPIRED`. Calling Execute again on the same dataset gets `409`. After a `FAILED` job, `POST /api/v1/datasets/{id}/retry` starts a new job with the same answer shape; earlier jobs stay in `/jobs`. A retry is refused with `409` unless every earlier job failed and none is blocked for review.

If the backend stops in the middle of an upload or a job, the next start reconciles it before serving requests: an interrupted upload shows `RECOVERY_REQUIRED`; an interrupted job either completes from a verified copy it had already made, or shows `FAILED` and can be retried. When the files left behind cannot be verified, the job shows a "Recovery requires review" error, every file is kept and retry is refused.

To follow a dataset, read its status, history or the file itself:

```bash
curl -s http://127.0.0.1:8080/api/v1/datasets/6e0c9db2-…/status
# {"datasetId":"6e0c9db2-…","uploadState":"STAGED","disposition":"STORED","jobId":"…","jobState":"COMPLETED",
#  "storageTier":"HOT","currentStep":"Processing completed","lastError":null,"cleanupPending":true}
curl -s 'http://127.0.0.1:8080/api/v1/datasets?page=0&size=20'
curl -s http://127.0.0.1:8080/api/v1/datasets/6e0c9db2-…/events
curl -s -OJ http://127.0.0.1:8080/api/v1/datasets/6e0c9db2-…/download
```

`/jobs` lists every processing attempt. Lists are paged with `page` and `size` (at most 100). Only a `STORED` dataset can be downloaded.

### 4. Start the frontend

In a second terminal, install the exact dependency versions from the lockfile, then start the dev server:

```bash
npm --prefix frontend ci
```

```bash
npm --prefix frontend run dev
```

Open `http://127.0.0.1:5173/v1` for the V1 screens. The page shows "Connected to DataOrbit" with the backend's version. If the backend is not running, it says it cannot reach the backend and offers **Try again**. Choose a CSV file and press **Upload**: the progress bar shows the bytes your browser has sent, and the file is reported as staged once the backend has recorded it with its SHA-256. Then press **Process file**. The page never shows a percentage for processing; it shows the step the backend has recorded. The **Datasets** table lists every upload, newest first; **Show** opens a dataset with its pipeline diagram, its processing attempts and events, **Retry processing** after a failure, and **Download CSV** once it is stored. While processing runs, the page reads the status every 1.5 seconds and stops when nothing is left to change.

The v2 web application, which is being built milestone by milestone, is at `http://127.0.0.1:5173`: sign in, choose a workspace, manage members and, as a platform administrator, accounts and workspaces, with live updates. It needs a first administrator, created at startup when `dataorbit.setup.admin-username` and `dataorbit.setup.admin-password-file` are set. The development server forwards `/api/v2` (and the `/api/v2/ws` WebSocket) to the backend, so the session cookie stays on the page's own origin.

### 5. Check the frontend

These are the same checks CI runs:

```bash
npm --prefix frontend run typecheck
```

```bash
npm --prefix frontend run lint
```

```bash
npm --prefix frontend test
```

```bash
npm --prefix frontend run build
```

### Settings

Defaults live in `backend/dataorbit-app/src/main/resources/application.yml`. Override any of them with an environment variable or a command-line argument, for example `--server.port=9090`.

| Setting | Default | Rule |
|---|---|---|
| `server.address` | `127.0.0.1` | Required; must be a literal loopback IP |
| `server.port` | `8080` | |
| `spring.datasource.url` | `jdbc:postgresql://127.0.0.1:5432/dataorbit` | |
| `spring.datasource.password` | from `DATAORBIT_DB_PASSWORD` | Required; no default |
| `dataorbit.frontend-origin` | `http://127.0.0.1:5173` | Required; the only browser origin the API accepts |
| `dataorbit.storage.root` | from `DATAORBIT_STORAGE_ROOT` | Required; no default. An absolute path to an existing directory that DataOrbit can read and write. DataOrbit never creates or removes it |
| `dataorbit.upload.max-bytes` | `250000000` | Positive; largest accepted upload, in decimal bytes |
| `dataorbit.validation.max-field-utf16-code-units` | `1000000` | Positive, at most 536,866,814; UTF-16 code units in one CSV field |
| `dataorbit.validation.max-record-bytes` | `4194304` | Positive; UTF-8 source bytes in one CSV record (4 MiB) |
| `dataorbit.validation.max-columns` | `1000` | Positive; fields in one CSV record |
| `dataorbit.validation.max-reported-issues` | `100` | Positive; issues kept in one validation report |
| `dataorbit.classification.hot-max-bytes` | `10000000` | Not negative; largest HOT size, in decimal bytes |
| `dataorbit.classification.warm-max-bytes` | `100000000` | Greater than the HOT maximum; largest WARM size, in decimal bytes |

Every setting is checked at startup, before any database migration. A changed HOT or WARM threshold takes effect at the next start and is recorded as a new classification-policy revision; earlier revisions are never changed.

### Continuous integration

Every pull request and every push to `main` runs the `backend` and `frontend` jobs in [`.github/workflows/ci.yml`](.github/workflows/ci.yml). Both must pass before a pull request can merge into `main`.

## Documentation

- [Engineering Handbook](docs/book/README.md): the approved design baseline, as a [PDF](docs/book/DataOrbit-V1-Handbook.pdf) and as [Markdown chapters](docs/book/chapters/)
- [Architecture decision records](docs/adr/README.md)
- [Milestones](docs/planning/milestones.md) and [initial backlog](docs/planning/initial-issues.md)
- [GitHub Engineering Standard](docs/engineering/GitHub-Engineering-Standard-v1.0.md) and [`CONTRIBUTING.md`](CONTRIBUTING.md)
- [Backup and restore runbook](docs/operations/backup-and-restore.md): `scripts/backup.sh`, `scripts/restore.sh`, `scripts/verify-restore.sh`
- [Verification matrix](docs/testing/verification-matrix.md): every handbook test ID and drill card mapped to its tests
- [V1 test report](docs/testing/v1-test-report.md) and [known limitations](docs/known-limitations.md)
- [`CHANGELOG.md`](CHANGELOG.md)

## Versioning

Semantic Versioning with `v`-prefixed tags. See [ADR-0005](docs/adr/0005-versioning-and-release-mapping.md). The software version, the handbook revision and the implementation milestone are tracked separately.

## License

Released under the [MIT License](LICENSE).
