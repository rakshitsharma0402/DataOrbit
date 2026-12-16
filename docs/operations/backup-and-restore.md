# Backup and restore

DataOrbit keeps its truth in two places: PostgreSQL (assets and versions, ingestion requests, jobs, events, tasks, exports, policy revisions; datasets on a V1 database) and the files under the storage root. DuckDB keeps no files between pipeline runs (each session's scratch directory is deleted after use), so these two are the whole state. A row refers to a file only by a provider and an object key, so the two must be backed up **together** and restored **together**. Restoring only the database, or only the bytes, leaves rows pointing at files that are missing or different (handbook chapter 20). Flyway migrations are not a backup: they describe the schema, not your data.

Three scripts in `scripts/` implement the procedure:

| Script | What it does |
|---|---|
| `backup.sh <parent-dir>` | Takes one coordinated backup set while the backend is stopped |
| `restore.sh <backup-dir> <new-db> <new-root>` | Restores a set into a new, empty database and a new, empty storage root, then verifies it |
| `verify-restore.sh <db> <root>` | Read-only OPS-01 check that every stored object matches its row |

They run on macOS (bash 3.2) and Linux and need the PostgreSQL client tools (`psql`, `pg_dump`, `pg_restore`) at least as new as the server. They read the same environment as the backend: `DATAORBIT_DB_PASSWORD` and, for a backup, `DATAORBIT_STORAGE_ROOT`. Optional: `DATAORBIT_DB_NAME` (backup source, default `dataorbit`), `DATAORBIT_DB_HOST` (default `127.0.0.1`), `DATAORBIT_DB_PORT` (5432), `DATAORBIT_DB_USER` (`dataorbit`).

## Take a backup

1. Stop the backend (Ctrl+C in its terminal). The frontend can stay up; it only talks to the backend.
2. Run, from the repository root:

   ```bash
   scripts/backup.sh ~/dataorbit-backups
   ```

The script first takes the backend's runtime ownership lock (the PostgreSQL advisory lock from ADR-0002) and holds it on its own session for the whole backup. That is how it knows the system is quiescent: if the backend is running, the lock is taken and the script stops with an error before writing anything; and while the backup runs, a backend that tries to start is refused. Nothing is inferred from timing.

It writes a new directory `dataorbit-backup-<UTC time>/` containing:

- `database.dump`: `pg_dump --format=custom` of the whole database, including `flyway_schema_history`.
- `storage.tar`: the storage root (staging, hot, warm, cold, quarantine).
- `manifest.txt`: backup time (UTC), DataOrbit version and git commit, database, PostgreSQL and `pg_dump` versions, Flyway schema version, number of policy revisions, the storage root and the number of files, then on a v2 database the asset versions by state, ingestion requests by disposition and completed exports, or on a V1 database the dataset counts by disposition (the facts the v2 upgrade compares, specification 07). No passwords.

The scripts work the same on a V1 and a v2 database. In the Docker Compose package they run in the `tools` service: see [`deploy/README.md`](../../deploy/README.md#backup-and-restore).
- `SHA256SUMS`: checksums of the three files above.

Keep the backup directory outside the storage root (the script refuses one inside it) and preferably on another disk. Start the backend again when the script reports "Backup complete".

## Restore

A restore never writes over existing data. It goes into a new database and a new storage root, which you check before you switch to them.

1. Create an empty database owned by `dataorbit`, as in `docs/setup.md`:

   ```bash
   psql -d postgres -c "CREATE DATABASE dataorbit_restore OWNER dataorbit ENCODING 'UTF8' TEMPLATE template0;"
   ```

2. Restore into it and a new directory:

   ```bash
   scripts/restore.sh ~/dataorbit-backups/dataorbit-backup-<time> dataorbit_restore ~/dataorbit-storage-restore
   ```

   The script checks the set against `SHA256SUMS`, refuses a database that already has tables or a directory that is not empty, restores both stores, and runs `verify-restore.sh`. It fails if any retained object is missing or differs.

3. Start the backend on the restored copy and check it:

   ```bash
   DATAORBIT_STORAGE_ROOT=~/dataorbit-storage-restore \
     java -jar backend/dataorbit-app/target/dataorbit-app-<version>.jar \
     --spring.datasource.url=jdbc:postgresql://127.0.0.1:5432/dataorbit_restore
   ```

   Open the UI, look at a few datasets and download one.

4. To make the restored copy your main installation, point your settings at it: set `DATAORBIT_STORAGE_ROOT` to the restored root and `spring.datasource.url` (in `config/application.yml` or as the argument above) to the restored database. Keep the old database and root until you are satisfied; drop them yourself afterwards.

On startup the backend runs its normal reconciliation. A job that was interrupted before the backup (which the backend was stopped for) is handled from evidence, exactly as after a crash.

## Check an installation without restoring

`verify-restore.sh` is read-only and can check any stopped installation:

```bash
scripts/verify-restore.sh dataorbit "$DATAORBIT_STORAGE_ROOT"
```

On a v2 database it checks every object the database says exists: each available asset version, quarantined upload, staged upload still waiting for its job and completed export. Each must exist under the root as a regular file reached without symlinks, through a plain relative key, with the recorded size and SHA-256. A deleted version is checked when its bytes are still there; when they are gone it is only noted, since its purge may already have removed them. On a V1 database it checks every `STORED` or `QUARANTINED` dataset's retained object the same way. It prints one line per object and exits non-zero on any mismatch.

## OPS-01 rehearsal

Rehearsed on 2026-12-05 in a Linux container (PostgreSQL 16.15, OpenJDK 25, DataOrbit 0.1.0 at `9a264ad`). Source: a fresh database `dataorbit_ops` and storage root.

1. Uploaded and executed: a valid 40-byte file (STORED, HOT), a valid 12,000,001-byte file (STORED, WARM) and an invalid CSV (QUARANTINED). Uploaded a fourth file without executing it (STAGED, disposition NONE).
2. With the backend running, `backup.sh` refused: "the DataOrbit backend is running on database dataorbit_ops". Nothing was written.
3. With the backend stopped, `backup.sh` produced the set: a 26 KB dump, a 24 MB tar, the manifest (Flyway version 3, `NONE=1 QUARANTINED=1 STORED=2`, 7 files) and `SHA256SUMS`.
4. `restore.sh` refused a non-empty target directory and a target database that already had tables.
5. `restore.sh` into a new database `dataorbit_restore` and a new root: checksums verified, both stores restored, `verify-restore.sh` reported "checked 3 retained objects: 3 match, 0 do not".
6. The backend started on the restored database and root. Both stored datasets downloaded with a SHA-256 equal to the originally uploaded file. The quarantined dataset's download was refused (409), as it must be. The staged-only dataset kept its state.
7. Negative check: after one byte of a restored object was changed, `verify-restore.sh` reported "MISMATCH ... SHA-256 does not match the recorded value" and exited 1.

Result: the database and the bytes agree after restore (OPS-01 passes).

Repeat the rehearsal after a migration or a storage layout change, and before relying on a backup you have not restored yet.
