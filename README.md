# DataOrbit

A single-host data platform. DataOrbit takes data files in (CSV, JSON, JSON Lines, Parquet), validates them as streams, keeps every version in a catalog with its schema, quality results, storage tier and lineage, transforms them with pipelines written as YAML or JSON with SQL on embedded DuckDB, and hands results out as downloads that are checked before a byte is served. Workspaces, roles and an append-only audit log keep it multi-user; a review queue holds anything whose evidence is unclear, because DataOrbit never guesses about stored bytes.

> **Status:** v2.0.0, the core data platform. V1 (a local, single-user CSV ingestion and tiered-storage system) was released as [`v1.0.0`](https://github.com/rakshitsharma0402/DataOrbit/releases/tag/v1.0.0) and upgrades in place ([upgrade guide](docs/operations/upgrading-from-v1.md)). v3 is the final planned major version.

## What v2 delivers

| Area | Capabilities |
|---|---|
| Accounts and workspaces | Local accounts, server-side sessions, CSRF protection, sign-in rate limiting; workspaces with the roles viewer, member and administrator; platform administration |
| Catalog | Assets with immutable versions, owners, tags and search; detected schemas and schema changes; HOT, WARM and COLD tiers by exact byte size with the policy revision recorded; deletion with a purge window |
| Formats | CSV (comma, `;`, `\|` or tab; `#` comment lines), JSON, JSON Lines, Parquet; validated as streams in bounded memory |
| Ingestion and quality | Browser upload with real progress; durable jobs with measured live progress; quarantine of invalid content; quality rules and a profile for every version |
| Pipelines | Definitions as YAML or JSON with versions, drafts and activation; SQL (DuckDB, bound parameters), native transformations, quality checks; cron and one-time schedules; all outputs registered or none |
| Lineage and delivery | Upstream and downstream lineage graphs; exports and downloads verified by size and SHA-256 |
| Operations | Review queue, audit log, overview with health, actuator health and metrics, backup and restore scripts, Docker Compose package with TLS |

Each capability is described in the [user guide](docs/user-guide.md); what v2 does not do is in [known limitations](docs/known-limitations.md).

## Quick start with Docker Compose

Needs Docker Engine with Compose v2. From the repository root:

```bash
cp deploy/.env.example deploy/.env          # set DATAORBIT_HOSTNAME and DATAORBIT_PUBLIC_ORIGIN
mkdir -p deploy/secrets && chmod 700 deploy/secrets
openssl rand -hex 24 > deploy/secrets/db_password
printf '%s' 'a long administrator password' > deploy/secrets/admin_password
chmod 644 deploy/secrets/db_password deploy/secrets/admin_password   # readable inside the containers
docker compose -f deploy/compose.yaml --env-file deploy/.env up -d --wait
```

Then open the public origin (for example `https://localhost:8443`) and sign in as the administrator named in `deploy/.env` (`DATAORBIT_ADMIN_USERNAME`). Certificates, backups, upgrades and the V1 upgrade path are in the runbook: [`deploy/README.md`](deploy/README.md). Release images are published to GitHub Packages for each release tag.

## Architecture at a glance

One Spring Boot application (a modular monolith of twenty Maven modules) with embedded job execution and embedded DuckDB, PostgreSQL for all state, a local storage root for bytes, and a React web application. Modules form an acyclic graph; only their `api` packages cross module boundaries, and each module's SQL names only its own tables (enforced by the build and `ArchitectureTest`).

| Module | Responsibility |
|---|---|
| `kernel`, `configuration` | Shared value types, events, outbox, access-control port; validated startup settings |
| `identity` | Accounts, sessions, workspaces, membership and roles |
| `catalog` | Assets, versions, tags, search, deletion and purge |
| `formats` | Format providers (CSV, JSON, JSON Lines), schema detection and changes |
| `quality` | Quality rules, reports and profiles |
| `ingestion`, `extensions` | Ingestion requests, staging, the ingestion job; connector contracts and the file-upload connector |
| `pipelines`, `processing` | Pipeline definitions, validation, planning and runs; DuckDB transformations, SQL and the Parquet provider |
| `execution` | Durable jobs, executor, retries, cancellation, recovery, schedules, maintenance tasks, runtime ownership |
| `storage-api`, `storage-local`, `classification` | Storage contract (ten operations), the local filesystem provider, tier choice |
| `lineage`, `delivery`, `governance`, `observability` | Lineage graph; exports and verified downloads; audit log; overview counters and health |
| `web`, `dataorbit-app` | `/api/v2` controllers, WebSocket and OpenAPI; assembly and startup |

**Stack:** Java 25 ([ADR-0006](docs/adr/0006-java-25-baseline.md)), Spring Boot 4.2, PostgreSQL with Flyway and JdbcClient ([ADR-0001](docs/adr/0001-persistence-with-jdbcclient-and-flyway.md)), DuckDB ([ADR-0009](docs/adr/0009-embedded-duckdb-for-pipeline-sql.md)), React 19 with TypeScript and Vite, Caddy and Docker Compose ([ADR-0013](docs/adr/0013-tls-reverse-proxy-in-compose.md)). Design baseline: the [v2 engineering book](docs/book/v2/DataOrbit-v2-Engineering-Book.md) and the [v2 specifications](docs/design/v2/README.md).

## Development setup

Toolchain (JDK 25, Maven 3.9+, Node.js 24, PostgreSQL, Git) and the local database: [`docs/setup.md`](docs/setup.md). In short:

```bash
export DATAORBIT_DB_PASSWORD='<database password>'
mkdir -p "$HOME/dataorbit-storage" && export DATAORBIT_STORAGE_ROOT="$HOME/dataorbit-storage"

mvn -f backend/pom.xml verify                 # build, architecture checks and all backend tests
npm --prefix frontend ci

umask 077 && printf '%s\n' 'a long password' > "$HOME/.dataorbit-admin-password"
java -jar backend/dataorbit-app/target/dataorbit-app-2.0.0.jar \
  --dataorbit.setup.admin-username=admin \
  --dataorbit.setup.admin-password-file="$HOME/.dataorbit-admin-password"   # first start only
npm --prefix frontend run dev                 # http://127.0.0.1:5173
```

Run directly, the backend listens on `http://127.0.0.1:8080` (loopback only) and accepts one browser origin, the Vite server at `http://127.0.0.1:5173`, which forwards `/api/v2` to it. `curl http://127.0.0.1:8080/api/v2/version` checks it is up. The administrator settings are only needed while the database has no account; delete the password file afterwards.

Checks:

| What | Command |
|---|---|
| Backend tests | `mvn -f backend/pom.xml verify` |
| 250 MB ingestion and pipeline runs (opt-in) | `mvn -f backend/pom.xml -P large-file verify` |
| Frontend | `npm --prefix frontend run typecheck`, `run lint`, `test`, `run build` |
| Browser end-to-end (against a running deployment) | `npm --prefix frontend run e2e` ([`frontend/e2e/README.md`](frontend/e2e/README.md)) |
| Deployment, failure drills, backup rehearsal | `deploy/smoke-test.sh`, `deploy/failure-drills.py`, `deploy/rehearse-backup.sh` with `deploy/.env` |

CI ([`.github/workflows/ci.yml`](.github/workflows/ci.yml)) runs the backend and frontend jobs and the Compose deployment job (smoke test, browser tests, drills, backup rehearsal) on every pull request and push to `main`.

### Settings

Defaults are in `backend/dataorbit-app/src/main/resources/application.yml`; override them with environment variables or `--name=value` arguments. Every setting is checked at startup, and a bad value stops the start with the setting's name. The main ones:

| Setting | Default | Meaning |
|---|---|---|
| `spring.datasource.url`, `spring.datasource.password` | `jdbc:postgresql://127.0.0.1:5432/dataorbit`, from `DATAORBIT_DB_PASSWORD` | Database; the password has no default |
| `dataorbit.storage.root` | from `DATAORBIT_STORAGE_ROOT` | Absolute path of an existing directory for stored bytes; never created or removed by DataOrbit |
| `server.address`, `server.port` | `127.0.0.1`, `8080` | A literal loopback address, except behind the Compose TLS proxy (`dataorbit.web.tls-proxy`) |
| `dataorbit.web.allowed-origin` | `http://127.0.0.1:5173` | The only browser origin the API accepts |
| `dataorbit.ingestion.upload.max-bytes` | `250000000` | Largest upload, decimal bytes |
| `dataorbit.formats.csv.*` | record 4,194,304 bytes, field 1,000,000 UTF-16 units, 1,000 columns, 100 reported issues | CSV limits |
| `dataorbit.storage.classification.hot-max-bytes`, `warm-max-bytes` | `10000000`, `100000000` | Tier boundaries; a change becomes a new policy revision |
| `dataorbit.ingestion.quarantine-retention`, `dataorbit.catalog.deletion-retention` | `7d`, `7d` | How long invalid files and deleted versions keep their bytes |

Identity, jobs, schedules, DuckDB and outbox settings are listed in [`docs/setup.md`](docs/setup.md). V1 setting names that v2 renamed stop the start and name their replacement.

## Repository layout

```text
DataOrbit/
├── backend/          Maven parent project and the twenty modules
├── frontend/         React + TypeScript web application (src/v2) and browser tests (e2e)
├── deploy/           Docker Compose package: images, compose files, runbook, checks and drills
├── scripts/          Backup, restore and verification scripts
├── docs/
│   ├── book/         V1 handbook and the v2 engineering book
│   ├── design/v2/    v2 specifications, pipeline schema and examples, performance scripts
│   ├── adr/          Architecture decision records
│   ├── api/          OpenAPI document of /api/v2
│   ├── operations/   Backup and restore, upgrading from V1
│   ├── testing/      Test reports, migration rehearsal, verification matrix
│   ├── releases/     Release notes
│   └── planning/     Milestones and backlogs
└── .github/          Workflows, Dependabot, issue and pull request templates
```

## Roadmap

| Version | Scope | Status |
|---|---|---|
| V1 | Local CSV ingestion, validation and tiered storage (milestones 1 to 7) | Released as `v1.0.0` |
| v2 | Core data platform (milestones M0 to M6, below) | Released as `v2.0.0` |
| v3 | Visual pipeline editor, connectors and S3 storage, external processing and streaming, single sign-on, dashboards and alerts, SDK, CLI and plugins, hardened Compose with online backup | Planned; the final major version |

| v2 milestone | Content |
|---|---|
| M0 | Product and technical foundations: specifications and ADRs |
| M1 | Platform kernel, accounts, workspaces, live updates, design system |
| M2 | Asset catalog, storage contract, formats and schemas |
| M3 | Durable jobs, unified ingestion, data quality, review actions |
| M4 | Code-defined pipelines, SQL nodes, schedules |
| M5 | Lineage, delivery, audit log, overview |
| M6 | V1 migration, retirement of `/api/v1`, performance, Docker Compose package, browser tests, security review, failure drills |

Evidence for each milestone: [`docs/testing/v2-test-report.md`](docs/testing/v2-test-report.md). Planning: [`docs/planning/v2-backlog.md`](docs/planning/v2-backlog.md) and the GitHub milestones prefixed "V2".

## Documentation

- [User guide](docs/user-guide.md), [upgrading from V1](docs/operations/upgrading-from-v1.md), [known limitations](docs/known-limitations.md), [v2.0.0 release notes](docs/releases/v2.0.0.md)
- [Docker Compose runbook](deploy/README.md) and [backup and restore](docs/operations/backup-and-restore.md)
- [v2 engineering book](docs/book/v2/DataOrbit-v2-Engineering-Book.md), [v2 specifications](docs/design/v2/README.md), [architecture decision records](docs/adr/README.md), [OpenAPI document](docs/api/openapi-v2.json)
- [v2 test report](docs/testing/v2-test-report.md) and [migration rehearsal](docs/testing/v2-migration-rehearsal.md)
- V1: [Engineering Handbook](docs/book/README.md), [V1 test report](docs/testing/v1-test-report.md), [verification matrix](docs/testing/verification-matrix.md)
- [GitHub Engineering Standard](docs/engineering/GitHub-Engineering-Standard-v1.0.md), [`CONTRIBUTING.md`](CONTRIBUTING.md), [`CHANGELOG.md`](CHANGELOG.md)

## Versioning

Semantic Versioning with `v`-prefixed tags ([ADR-0005](docs/adr/0005-versioning-and-release-mapping.md)). Only `v1.0.0` and `v2.0.0` are tagged.

## License

Released under the [MIT License](LICENSE).
