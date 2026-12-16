# Upgrading from V1 (1.0.0) to v2

This guide moves a DataOrbit V1 1.0.0 installation (database and storage root) to v2.0.0. Every dataset, job, event and maintenance task comes along; no stored byte is moved or rewritten. The design and the exact mapping are in [specification 07](../design/v2/07-v1-migration.md); this page is the procedure.

The upgrade is one-way: after it, V1 1.0.0 cannot run on the migrated database. Going back means restoring the backup taken in step 2 (see "Rollback").

## What changes

| V1 | v2 |
|---|---|
| A dataset stored as HOT, WARM or COLD | An ingestion request (result `REGISTERED`), and an asset in the default workspace with version 1 holding the same bytes, size, SHA-256, tier and policy revision. The asset is named after the original filename without `.csv` (a name already taken gets the first 8 characters of the dataset ID appended). Its schema is detected by a one-time background job after the first start. |
| A quarantined dataset | An ingestion request in quarantine with the same expiry. No asset: invalid files never became usable data. |
| An expired or unfinished dataset | An ingestion request with the same state, kept as history. An upload that was in progress becomes `RECOVERY_REQUIRED` and shows in the review queue. |
| Jobs, events, maintenance tasks | v2 jobs, job events and maintenance tasks with the same IDs. A maintenance task that was running becomes `BLOCKED` for review. |
| The V1 tables | Kept read-only as `v1_archive_*` tables. |
| No accounts | A first platform administrator, created at the first v2 start, administers the default workspace. |
| `/api/v1` and the V1 screens | Retired. `/api/v1/**` answers `410 API_VERSION_RETIRED`; scripts must move to `/api/v2` (`docs/api/openapi-v2.json`). |

Settings that v2 renamed stop the start with a message that names the new setting:

| V1 setting | v2 setting |
|---|---|
| `dataorbit.upload.max-bytes` | `dataorbit.ingestion.upload.max-bytes` |
| `dataorbit.validation.*` | `dataorbit.formats.csv.*` |
| `dataorbit.classification.hot-max-bytes`, `warm-max-bytes` | `dataorbit.storage.classification.*` |
| `dataorbit.maintenance.enabled`, `interval` | `dataorbit.execution.maintenance.*` |
| `dataorbit.frontend-origin` | `dataorbit.web.allowed-origin` |

`DATAORBIT_DB_PASSWORD`, `DATAORBIT_STORAGE_ROOT` and the `spring.datasource.*` settings keep their names.

## Before starting

- DataOrbit V1 1.0.0 on the same database and storage root that will be upgraded, and its `scripts/` folder (from the `v1.0.0` tag).
- The v2.0.0 application: the jar built from the `v2.0.0` tag (`mvn -f backend/pom.xml package`), or the Docker Compose package (`deploy/README.md`, section "Upgrading from V1").
- Free disk for one full backup (database dump plus every stored object).
- A username and a password file for the first administrator (`docs/setup.md`, "V2 sign-in and settings").

## Procedure (direct run)

1. **Settle V1.** Start V1 1.0.0 once and stop it with Ctrl+C. Its startup reconciliation settles every job and task it can prove, so as few rows as possible arrive in v2 needing review. No upload or Execute may be running.
2. **Back up.** With V1 stopped: `scripts/backup.sh <backup-folder>` (V1 runbook, `docs/operations/backup-and-restore.md`). The script takes the ownership lock, so it also proves V1 is stopped. Note the folder it prints (`dataorbit-backup-<UTC time>`).
3. **Check V1.** `scripts/verify-restore.sh dataorbit "$DATAORBIT_STORAGE_ROOT"` on the live installation (read-only). Every stored object must match its row. A failure means the V1 installation is already inconsistent: stop and investigate under V1; never migrate it.
4. **Rename settings.** Move any renamed V1 setting (table above) in `config/application.yml`, environment variables or start scripts to its v2 name.
5. **Start v2 once with the backup named**, plus the first administrator:

   ```bash
   java -jar dataorbit-app-2.0.0.jar \
     --dataorbit.migration.v1-backup=<backup-folder>/dataorbit-backup-<UTC time> \
     --dataorbit.setup.admin-username=admin \
     --dataorbit.setup.admin-password-file="$HOME/.dataorbit-admin-password"
   ```

   Before any migration runs, v2 checks the backup set's checksums and that its manifest matches the live database and storage root; without a matching set it refuses to start on a V1 database and says why. Then it migrates in one transaction (any difference in its own row checks rolls everything back and leaves V1's database exactly as it was), checks the size and SHA-256 of every migrated object before it accepts a connection, and queues the schema detection of migrated versions.
6. **Check the result.** `scripts/verify-migration.sh dataorbit "$DATAORBIT_STORAGE_ROOT"` repeats the checks read-only (row counts, dispositions, job states, every object's size and SHA-256, pending tasks, no shared objects) and exits non-zero on any mismatch. Sign in, open **Catalog** and download a migrated version; open **Review** for anything that arrived needing review.
7. **Later starts** need neither `dataorbit.migration.v1-backup` nor the administrator settings. Delete the password file. Keep the backup until the new installation has been used for a while.

The Docker Compose package follows the same steps through its own backup set and override file: `deploy/README.md`, "Upgrading from V1".

## Rollback

1. Stop v2.
2. Restore the step 2 backup into a new, empty database and storage root: `scripts/restore.sh <backup> <new-database> <new-root>` (it verifies the result).
3. Start V1 1.0.0 on the restored database and root.

If the migration itself failed at step 5, the original database is unchanged and V1 can start on it directly. After a successful upgrade, work done in v2 since (new ingestions, pipelines) is lost by a rollback.

## Evidence

The procedure was rehearsed on synthetic V1 databases in CI (`V1DataMigrationTest`, `V1UpgradeStartupTest`) and on a copy of a real V1 installation: `docs/testing/v2-migration-rehearsal.md`.
