# V1 to v2 migration rehearsal

Evidence for the rehearsal of specification 07, section 10 (issue #124). Part 1 runs in CI on every pull request. Part 2 is a recorded run on a copy of a real V1 installation.

## 1. Synthetic fixtures (CI)

`V1DataMigrationTest` builds a V1 database the way V1 1.0.0 left it (migrations 1 to 3) and inserts:

| What | Rows |
|---|---|
| Upload states | `INITIALIZED`, `UPLOADING`, `RECOVERY_REQUIRED`, `STAGED` |
| Dispositions | `NONE`, `STORED` (four, two of them with names that collide case-insensitively, one without an extension, one named only `.csv`), `QUARANTINED`, `EXPIRED` |
| Job states | `PENDING`, `VALIDATING`, `CLASSIFYING`, `COMPLETED`, `FAILED`, `FAILED` with `retry_blocked`, and a dataset with a failed job followed by a completed one |
| Events | upload events without a job, job events with steps |
| Tasks | `STAGING_CLEANUP` and `QUARANTINE_EXPIRY` in `PENDING`, `RUNNING` and `COMPLETED` |
| Policies | two revisions, each used by a stored dataset |

It then runs every v2 migration in one transaction and checks each V1 row against the v2 row it became: request IDs, states and references; job states, steps and failure codes of specification 04, with one finished attempt each and the events in order; assets, version facts (object key, size, SHA-256, tier, policy revision, source job) and names (`REPORT (d0000009)` for the collision); `INGESTED_FROM` lineage labels; tasks (the running one `BLOCKED` with a review note); overview counter changes; the queued `SCHEMA_BACKFILL` job; the migration record; and that every `v1_archive_*` table and `storage_classification_policies` refuse changes. Two more cases: a dataset with two completed jobs (a row V1 never writes) makes the migration refuse with `DOR02` and leaves the V1 database untouched, with no v2 table and Flyway still at version 3; an empty V1 database migrates without a backfill job or a migration record.

`V1UpgradeStartupTest` starts the application on a V1 database:

| Case | Result |
|---|---|
| No `dataorbit.migration.v1-backup` | Startup stops before any migration (`InvalidStartupSettingException` naming the setting); Flyway still at version 3 |
| Backup set with a different file count, or a changed `storage.tar` | Startup stops before any migration and names the failed check |
| Matching backup set | Migration to version 24, stored objects verified at startup (`verified_objects` 1), the `SCHEMA_BACKFILL` job succeeds and the version gets its schema; the next start needs no backup set |
| Stored object changed after the backup | Startup stops before serving with `V1ImportVerificationException` naming the request; nothing is changed; with the original bytes back, the next start verifies and serves |
| Pending cleanup task whose staged object is gone | Startup stops naming the task (`MISSING`); with the object back, the next start verifies 2 objects |

`scripts/verify-migration.sh` was run on a database migrated with `psql` from the same migration files: all row checks and the version's object passed (exit 0); after one byte of the stored file changed it reported the SHA-256 mismatch and exited 1.

## 2. Real data (recorded)

To run on a copy of the development Mac's V1 installation (`dataorbit` database, `$HOME/dataorbit-storage`), following specification 07, section 5:

1. Start V1 1.0.0 once and stop it; `scripts/backup.sh <dir>`.
2. `scripts/restore.sh <dir> <new-db> <new-root>`; `scripts/verify-restore.sh <new-db> <new-root>`.
3. Start v2 on the copy with `dataorbit.migration.v1-backup=<dir>` and record the migration and verification times.
4. `scripts/verify-migration.sh <new-db> <new-root>`.
5. Download every migrated version through `/api/v2` and compare its SHA-256 with the V1 value.
6. Ingest a new file and run a pipeline on a migrated asset.
7. Roll back: restore the backup into another new database and root and start V1 1.0.0 on it.

### Results (2026-12-16)

The development Mac's V1 1.0.0 installation (database at Flyway version 3): 6 datasets (3 `STORED`, 3 `QUARANTINED`, all `STAGED`), 6 completed jobs, 51 events, 9 maintenance tasks (6 completed `STAGING_CLEANUP`, 3 `QUARANTINE_EXPIRY` pending and already due), 1 policy revision, 6 stored files of 183 MB. The original database and storage root were only read. v2 was built from `test/v2-release-verification` at `db70d1d`.

| Step | Result |
|---|---|
| 1. Backup | Backup set with Flyway 3, `QUARANTINED=3 STORED=3`, 6 files |
| 2. Restore into a new database and root | `verify-restore.sh`: 6 of 6 objects match |
| 3. First v2 start on the copy | Backup-set check passed; 21 migrations (V4 to V24) in one transaction in 0.125 s; stored-object check of 9 objects (6 migrated, 3 of pending tasks) in 0.10 s; startup 2.44 s; `SCHEMA_BACKFILL` succeeded in 2.1 s (3 schemas, 0 unreadable). Migration record: 6 requests (3 registered, 3 quarantined), 6 jobs, 27 job events, 24 upload events, 9 tasks |
| 4. `verify-migration.sh` | Requests 6, dispositions `QUARANTINED=3 REGISTERED=3` (3 quarantined in V1 and expired since), versions 3, assets 3, jobs 6, attempts 6, events 51, tasks 9, no job state off the mapping, no shared object, all 3 version objects match: exit 0 |
| 5. Through `/api/v2` (second start 2.21 s) | 3 migrated assets listed; every version downloaded with the V1 size and SHA-256 (174,157,585 bytes in 0.34 s; 17,317,579 bytes in 0.03 s; 749 bytes in 0.01 s); a new 51-byte CSV `REGISTERED` in 1.08 s; a SQL pipeline over a migrated asset into Parquet `SUCCEEDED` in 1.05 s |
| 6. Rollback | The same backup set restored into another new database and root (6 of 6 objects match); V1 1.0.0 started in 1.11 s and lists the 6 datasets |
| 7. Cleanup | Both copies, the backup set and the throwaway account were removed |

Finding: the 3 overdue `QUARANTINE_EXPIRY` tasks ran at v2's first maintenance pass, so the 3 quarantined requests became `EXPIRED` and their files were removed from the copy, as V1 1.0.0 also does at its next start (the rollback run showed the same). The first `verify-migration.sh` run reported this as a disposition mismatch; the script now counts a request that was `QUARANTINED` in V1 and is `EXPIRED` now as `QUARANTINED` and prints how many (specification 07, section 6), and the run above is with that fix.
