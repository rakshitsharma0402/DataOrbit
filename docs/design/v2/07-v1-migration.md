# V1 to V2 migration strategy

- Status: Accepted for implementation (V2 M0)
- Issue: #90
- Book references: sections 2.9, 3.8, 7.9, 10.10, 10.11
- Builds on: [03 Data model](03-data-model.md), [04 Job state model](04-job-state-model.md), [Backup and restore runbook](../../operations/backup-and-restore.md)

v2 upgrades a V1 installation in place (book 2.9): the same PostgreSQL database and the same storage root, after a verified backup. This document defines what is migrated and how, what is not, the order of steps, how the result is verified, how to roll back, and the rehearsal that M6 runs on a copy of real V1 data.

## 1. Principles

1. **No stored byte is moved, rewritten or deleted by the migration.** V1 objects keep their object keys; v2 rows point at them. Only the normal v2 lifecycle (staging cleanup, quarantine expiry, version purge), with its checksum-verified maintenance tasks, may remove bytes later.
2. **Nothing is lost.** Every V1 row reaches a v2 table or a read-only archive table. History (jobs, events, tasks, policy revisions) is kept.
3. **All or nothing.** The data migration runs as one Flyway migration in one transaction (PostgreSQL DDL is transactional). It either completes or leaves the V1 database exactly as it was.
4. **Backup first, verified before and after.** The migration refuses to start without a confirmed backup set, and the result is verified against the storage root before the application serves requests.
5. **Uncertain evidence is never resolved by guessing.** Anything whose outcome V1 itself could not prove becomes `RECOVERY_REQUIRED` or `BLOCKED` in v2, with its bytes kept (document 04).
6. **Identifiers are kept** where they have a v2 equivalent: a V1 `dataset_id` becomes the ingestion `request_id`, a V1 `job_id` stays the v2 `job_id`, a V1 `task_id` stays the `task_id`, a V1 `policy_id` stays the `policy_id`. Logs, backups and support conversations about V1 data stay traceable after the upgrade.

## 2. When the V1 tables change

During M1 to M5 the V1 code and its tables stay untouched in the same application: v2 adds only new tables, and `/api/v1` keeps working on V1 data. The one exception is the classification policy table, which v2 versions reference from M2: v2 reads it through the Storage domain contract under its V1 name `classification_policies`, and the M6 migration renames it to `storage_classification_policies` (foreign keys follow a rename automatically). The V1 data migration and the removal of the V1 code and `/api/v1` both happen in M6.

## 3. What is migrated

Every V1 table and storage area has a path:

| V1 source | v2 destination | How |
|---|---|---|
| `classification_policies` | `storage_classification_policies` | Renamed in place. Rows, constraints and immutability triggers unchanged. |
| `datasets`, disposition `STORED` | `ingestion_requests` (disposition `REGISTERED`) + `catalog_assets` + `catalog_asset_versions` (version 1) + `lineage_edges` (`INGESTED_FROM`) | The request keeps the dataset ID, filename, sizes, SHA-256 and staging reference. A new asset in the default workspace, named after the original filename (without the `.csv` extension; a name already taken gets ` (<first 8 characters of the dataset ID>)` appended). Version 1 holds the V1 retained reference, size, SHA-256, tier and the policy revision from the job that stored it, format `csv` with the strict V1 dialect (comma, no comment lines). `schema_id` is filled afterwards by a schema backfill job (section 5). |
| `datasets`, disposition `QUARANTINED` | `ingestion_requests` (disposition `QUARANTINED`) | Quarantine reference and expiry kept. No asset: invalid files never became usable data in V1 either. Their `QUARANTINE_EXPIRY` task continues in v2. |
| `datasets`, disposition `EXPIRED` | `ingestion_requests` (disposition `EXPIRED`) | History only; the bytes were already removed by V1. |
| `datasets`, disposition `NONE` | `ingestion_requests` (disposition `NONE`) | Upload state kept (`INITIALIZED`, `STAGED`, `RECOVERY_REQUIRED`); `UPLOADING` becomes `RECOVERY_REQUIRED` (document 04, section 8). A `STAGED` request with no active job can be submitted in v2. |
| `processing_jobs` | `execution_jobs` (kind `INGESTION`) + `execution_job_attempts` (attempt 1) | State mapping of document 04, section 8. `subject_id` is the request ID. The job's classification provenance is carried by the version it created. `safe_diagnostic` and timestamps kept. |
| `processing_events` with a job | `execution_job_events` | Same event IDs, types, timestamps and payloads, inserted in V1 `event_sequence` order. |
| `processing_events` without a job (upload events) | `ingestion_v1_events` (append-only archive, owned by ingestion) | Same columns. Shown in the request's history in the v2 UI. |
| `maintenance_tasks` | `execution_maintenance_tasks` | Same IDs, types, targets, expected checksums and due times. `subject_id` is the request ID. `RUNNING` becomes `BLOCKED` (its owner run is gone and its outcome unknown). |
| Storage root `staging/` | Unchanged on disk | Still referenced by requests and pending `STAGING_CLEANUP` tasks. |
| Storage root `hot/`, `warm/`, `cold/` | Unchanged on disk | Referenced by catalog versions through their V1 keys. |
| Storage root `quarantine/` | Unchanged on disk | Referenced by quarantined requests and their expiry tasks. |
| `flyway_schema_history` | Unchanged | v2 migrations continue the same sequence after V1's `V3`. |
| Settings (`application.yml`, environment) | v2 settings | Mapping in section 4. |

After the rows are copied, the V1 tables `datasets`, `processing_jobs`, `processing_events` and `maintenance_tasks` are renamed to `v1_archive_datasets`, `v1_archive_processing_jobs`, `v1_archive_processing_events` and `v1_archive_maintenance_tasks` and protected by the `reject_history_change()` trigger. They are kept, read-only, through v2 so that any question about the migration can be answered from the original rows. They are dropped by a later release, never by v2.0.0.

### 3.1 New object keys and old ones together

New v2 objects get keys under a workspace prefix (`workspaces/<workspaceId>/...`). V1 objects keep their keys (`hot/<datasetId>/...`, `quarantine/<datasetId>/...`, `staging/<datasetId>/<attemptId>.csv`). Object keys are opaque to every module except `storage-local`, so both layouts work side by side; `storage-local` keeps accepting the V1 areas for reading, verified removal and inspection, with the same traversal and symlink checks. The `(provider, key)` uniqueness constraint on versions holds across both layouts.

## 4. Settings

| V1 setting | v2 setting |
|---|---|
| `dataorbit.storage.root` (`DATAORBIT_STORAGE_ROOT`) | Same |
| `DATAORBIT_DB_PASSWORD`, `spring.datasource.*` | Same; in the Compose package the password is supplied as a secret file |
| `dataorbit.upload.max-bytes` | `dataorbit.ingestion.upload.max-bytes` |
| `dataorbit.validation.*` | `dataorbit.formats.csv.*` (same four limits) |
| `dataorbit.classification.hot-max-bytes`, `warm-max-bytes` | `dataorbit.storage.classification.*` (same meaning; a change is still a new policy revision) |
| `dataorbit.maintenance.enabled`, `interval` | `dataorbit.execution.maintenance.*` |
| `dataorbit.frontend-origin` | `dataorbit.web.allowed-origin` |
| `server.address` (loopback only) | Still loopback for direct runs; the Compose package binds the container network behind the TLS proxy (ADR for transport security) |

A V1 setting name found at v2 startup **fails startup** with a message that names its v2 replacement. Silently ignoring an old setting could, for example, quietly raise an upload limit someone had lowered.

## 5. Procedure

```mermaid
flowchart TB
    A[1. Start V1 1.0.0 once and stop it cleanly] --> B[2. Backup with scripts/backup.sh]
    B --> C[3. Pre-check with scripts/verify-restore.sh on the live database and root]
    C --> D[4. Create the first administrator account settings]
    D --> E[5. Start v2 with the backup confirmed]
    E --> F[6. Flyway: v2 schema, then the V1 data migration in one transaction]
    F --> G[7. Post-migration verification before serving]
    G -->|passes| H[8. Serve /api/v2; schema backfill runs]
    G -->|fails| R[Rollback: restore the backup into a new database and root, run V1]
```

*Figure 1. Upgrade order. Every step stops the procedure if it fails.*

1. **Quiesce V1.** Start V1 1.0.0 once and stop it with Ctrl+C. Its startup reconciliation settles every job and task it can prove, so as few rows as possible arrive in v2 as `RECOVERY_REQUIRED`. No upload or Execute may be running.
2. **Back up.** `scripts/backup.sh <dir>` (V1 runbook). It holds the runtime ownership lock, so it also proves V1 is stopped.
3. **Pre-check.** `scripts/verify-restore.sh <db> <root>` on the live installation (read-only). Every retained object must match its row. A failure means the V1 installation is already inconsistent: stop and investigate under V1, never migrate it.
4. **First administrator.** Provide the first platform administrator's username and a password file (`dataorbit.setup.admin-username`, `dataorbit.setup.admin-password-file`). The M1 migration creates the default workspace; this account becomes its administrator and the owner of nothing (V1 data has no owner; ownership is set later in the UI).
5. **Start v2** with `dataorbit.migration.v1-backup=<backup dir>`. Before Flyway runs, v2 reads that set's `manifest.txt` and `SHA256SUMS`, checks the checksums, and checks that the manifest's Flyway version, dataset counts and file count match the live database and root. Without a matching backup set, v2 refuses to start on a V1 database and says why. A V1 database whose `datasets` table is empty needs no backup set: there is nothing a restore could bring back.
6. **Migrate.** Flyway applies all v2 schema migrations, then the V1 data migration (section 3 of this document, with the job state mapping of document 04) in one transaction (`spring.flyway.group`). The migration (`V24__v1_data_migration.sql`) first refuses rows V1 never writes, then checks its own row counts, dispositions, state mapping and version facts against the archived V1 rows; any difference rolls the whole transaction back, and the V1 database stays exactly as it was. The V1 tables are kept as read-only `v1_archive_*` tables; `classification_policies` becomes `storage_classification_policies`.
7. **Verify** before the web layer starts (section 6). The database checks ran inside the migration; the stored objects are checked at this first start (`ingestion.application.V1ImportVerification`), before the web server accepts a connection: every migrated version, quarantined object and staged object of a request without an outcome must be finalized with its recorded size and SHA-256, and every pending task's object must exist with its expected SHA-256. A failure stops the application and changes nothing; the next start checks again. Success is recorded once in `ingestion_v1_migration`.
8. **Serve.** The application starts. A one-time background job (`SCHEMA_BACKFILL`, `catalog.application.SchemaBackfillJobHandler`) detects the CSV schema (header and column types) of every migrated version and fills `schema_id`; it only reads bytes, through the storage contract, and records its progress as a normal job. A version it cannot read keeps no schema and fails the job with the retryable code `SCHEMA_BACKFILL_INCOMPLETE` after every other version is done.

## 6. Verification

Run automatically at step 7 and available afterwards as `scripts/verify-migration.sh <db> <root>` (read-only):

| Check | Expected |
|---|---|
| Row counts | V1 `datasets` = v2 `ingestion_requests`; V1 `STORED` datasets = migrated assets = migrated versions; V1 jobs = migrated jobs = migrated attempts; V1 events = job events + `ingestion_v1_events`; V1 tasks = migrated tasks |
| Disposition counts | Equal per disposition, with `STORED` counted as `REGISTERED`, and a request that was `QUARANTINED` in V1 and is `EXPIRED` now counted as `QUARANTINED`: a quarantine whose expiry was already due expires at v2's first maintenance pass, as it would have at V1's next start (found in the real-data rehearsal; the script lists how many) |
| State mapping | Every migrated job's state equals the document 04 mapping of its archived V1 row |
| Checksums | Every migrated version's object exists through `storage-local`, has the recorded size, and its streamed SHA-256 equals the row's; same for quarantined objects |
| References | Every pending maintenance task names an object that exists with its expected checksum, or is `BLOCKED` |
| Uniqueness | No two versions share a `(provider, key)` |

A checksum mismatch or a missing object fails verification. It never changes or removes the object, and it never "repairs" the row: since the pre-check (step 3) passed on the same bytes, a mismatch means a defect in the migration, and the answer is rollback and a fix.

## 7. Rollback

The migration changes the database schema, so V1 1.0.0 cannot run on a migrated database. Rollback is therefore a restore:

1. Stop v2.
2. Restore the step 2 backup with `scripts/restore.sh <backup> <new-db> <new-root>` into a new, empty database and storage root (the V1 runbook; it verifies the result).
3. Start V1 1.0.0 on the restored database and root.

Because the migration never moves or deletes bytes, the original storage root is also still valid for V1 if the migration transaction itself failed (step 6), and the original database is unchanged in that case. After a successful migration, any v2 work done since (new uploads, pipelines) is lost by a rollback, which is why verification runs before anything is served.

## 8. What is not migrated

| Item | Why |
|---|---|
| Application log files | Not part of the V1 data; they stay where V1 wrote them. |
| Browser state of the V1 frontend | V1 keeps no durable state in the browser. |
| `/api/v1` | Retired in M6 (section 9). Scripts that call it must move to `/api/v2`. |
| A V1 `RUNNING` maintenance task's in-flight work | Its owner run is gone; it becomes `BLOCKED` for review rather than being resumed blindly. |

## 9. Retiring `/api/v1`

`/api/v1` is removed in M6, in the same pull request series as the data migration, once the rehearsal (section 10) has passed and the v2 web application covers upload, execute (now: ingest), status, history and download. From `v2.0.0` on, `/api/v1/**` answers `410 API_VERSION_RETIRED` (document 05). There is no release in which both versions are maintained.

## 10. Rehearsal in M6

1. **Synthetic fixtures (CI).** A migration test builds a V1 database by running the V1 schema and inserting one row for every combination that V1's constraints allow: every upload state, every disposition, every job state with and without `retry_blocked`, upload and job events, every task type and state, two policy revisions, and two datasets with the same filename. It runs the v2 migrations and asserts every row of the tables in sections 3 and 6.
2. **Real data (recorded).** Take a backup of a real V1 installation (the development Mac's `dataorbit` database and `$HOME/dataorbit-storage`), restore it into a new database and root, and run the full procedure of section 5 on that copy. Then:
   - run `scripts/verify-migration.sh`;
   - download every migrated version through `/api/v2` and compare SHA-256 with V1's recorded values;
   - ingest a new file and run a pipeline on a migrated asset;
   - run the rollback of section 7 and start V1 1.0.0 on the restored copy.
3. **Evidence.** Counts, timings, the verification output and any problem found go into `docs/testing/v2-migration-rehearsal.md`, linked from the v2 test report. The migration guide for users (book 9.9) is written from the rehearsal, not before it.

## 11. Backups in v2

`scripts/backup.sh`, `restore.sh` and `verify-restore.sh` are extended in M6 to the v2 schema: they verify catalog versions, quarantined requests and pending tasks instead of V1 datasets. The storage archive already covers everything under the storage root, including DuckDB spill and database files if a node writes any there. Backup still needs a short stop in v2 (V1 limitation L9 stays until online backup in v3).
