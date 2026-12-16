#!/usr/bin/env bash
# Coordinated backup of DataOrbit: the PostgreSQL database and the storage root, taken together as one
# set while the backend is stopped (handbook chapter 20, issue #69; v2: book 7.9, issue #126). It works on
# a V1 database (the set the v2 upgrade asks for) and on a v2 one. DuckDB keeps no files between runs
# (each session's scratch directory is deleted after use), so the database and the storage root are the
# whole state.
# Runbook:
# docs/operations/backup-and-restore.md
#
# Usage: scripts/backup.sh <backup-parent-directory>
#
# Needs: DATAORBIT_DB_PASSWORD, DATAORBIT_STORAGE_ROOT. Optional: DATAORBIT_DB_NAME (default dataorbit),
# DATAORBIT_DB_HOST, DATAORBIT_DB_PORT, DATAORBIT_DB_USER. Writes a new directory
# dataorbit-backup-<UTC time>/ with database.dump, storage.tar, manifest.txt and SHA256SUMS.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd -P)"
# shellcheck source=lib/common.sh
. "$SCRIPT_DIR/lib/common.sh"

[ $# -eq 1 ] || die "usage: scripts/backup.sh <backup-parent-directory>"
require_command psql
require_command pg_dump
require_command tar
require_password
DB_NAME="${DATAORBIT_DB_NAME:-dataorbit}"
[ -n "${DATAORBIT_STORAGE_ROOT:-}" ] || die "set DATAORBIT_STORAGE_ROOT (the backend's storage root)"
ROOT="$(real_dir "$DATAORBIT_STORAGE_ROOT")"
mkdir -p "$1"
PARENT="$(real_dir "$1")"
case "$PARENT/" in
    "$ROOT"/*) die "the backup directory must not be inside the storage root" ;;
esac

trap release_ownership_lock EXIT
note "Taking the runtime ownership lock on ${DB_NAME}, so the backend cannot run during the backup"
take_ownership_lock "$DB_NAME"

STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
OUT="$PARENT/dataorbit-backup-$STAMP"
[ ! -e "$OUT" ] || die "$OUT already exists"
mkdir "$OUT"

note "Dumping database ${DB_NAME}"
pg_dump -h "$DATAORBIT_DB_HOST" -p "$DATAORBIT_DB_PORT" -U "$DATAORBIT_DB_USER" -d "$DB_NAME" \
    --format=custom --no-owner --no-privileges --file="$OUT/database.dump"

note "Archiving the storage root"
tar -C "$ROOT" -cf "$OUT/storage.tar" .

# The lock session must still be alive, or the backend could have started part-way through.
kill -0 "$LOCK_PID" 2>/dev/null || die "the lock session ended during the backup; the set may be inconsistent. Delete $OUT and run again."

note "Writing the manifest"
REPO_DIR="$(cd "$SCRIPT_DIR/.." && pwd -P)"
{
    echo "DataOrbit backup"
    echo "backup_time_utc: $STAMP"
    echo "dataorbit_version: $(sed -n 's:.*<revision>\(.*\)</revision>.*:\1:p' "$REPO_DIR/backend/pom.xml" | head -n 1)"
    echo "git_commit: ${DATAORBIT_GIT_COMMIT:-$(git -C "$REPO_DIR" rev-parse --short HEAD 2>/dev/null || echo unknown)}"
    echo "database: ${DB_NAME} on ${DATAORBIT_DB_HOST}:${DATAORBIT_DB_PORT} as ${DATAORBIT_DB_USER}"
    echo "postgresql_server: $(db_value "$DB_NAME" "SHOW server_version")"
    echo "pg_dump: $(pg_dump --version)"
    echo "flyway_version: $(db_value "$DB_NAME" "SELECT max(version::int) FROM flyway_schema_history WHERE success")"
    echo "storage_root: ${ROOT}"
    if [ "$(db_value "$DB_NAME" "SELECT to_regclass('datasets') IS NOT NULL")" = "t" ]; then
        # A V1 database: the facts v2 compares before migrating it (specification 07, section 3).
        echo "classification_policy_revisions: $(db_value "$DB_NAME" "SELECT count(*) FROM classification_policies")"
        echo "datasets_by_disposition: $(db_value "$DB_NAME" "SELECT coalesce(string_agg(disposition || '=' || n, ' ' ORDER BY disposition), 'none') FROM (SELECT disposition, count(*) n FROM datasets GROUP BY disposition) d")"
    else
        echo "classification_policy_revisions: $(db_value "$DB_NAME" "SELECT count(*) FROM storage_classification_policies")"
        echo "asset_versions_by_state: $(db_value "$DB_NAME" "SELECT coalesce(string_agg(state || '=' || n, ' ' ORDER BY state), 'none') FROM (SELECT state, count(*) n FROM catalog_asset_versions GROUP BY state) v")"
        echo "ingestion_requests_by_disposition: $(db_value "$DB_NAME" "SELECT coalesce(string_agg(disposition || '=' || n, ' ' ORDER BY disposition), 'none') FROM (SELECT disposition, count(*) n FROM ingestion_requests GROUP BY disposition) r")"
        echo "completed_exports: $(db_value "$DB_NAME" "SELECT count(*) FROM delivery_exports WHERE state = 'COMPLETED'")"
    fi
    echo "files_in_storage_root: $(find "$ROOT" -type f | wc -l | tr -d ' ')"
} >"$OUT/manifest.txt"

(cd "$OUT" && for f in database.dump storage.tar manifest.txt; do echo "$(sha256_of "$f")  $f"; done) >"$OUT/SHA256SUMS"

release_ownership_lock
trap - EXIT
note "Backup complete: $OUT"
cat "$OUT/manifest.txt"
