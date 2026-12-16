#!/usr/bin/env bash
# Restores a DataOrbit backup set (made by backup.sh) into a NEW, empty database and a NEW, empty
# storage root, then runs verify-restore.sh (OPS-01). It never writes over existing data: it refuses a
# database that already has tables and a storage root that is not empty. Runbook:
# docs/operations/backup-and-restore.md
#
# Usage: scripts/restore.sh <backup-directory> <target-database> <target-storage-root>
#
# The target database must exist, be owned by role dataorbit and be empty; create it as in
# docs/setup.md, for example:
#   psql -d postgres -c "CREATE DATABASE dataorbit_restore OWNER dataorbit ENCODING 'UTF8' TEMPLATE template0;"
# Needs: DATAORBIT_DB_PASSWORD. Optional: DATAORBIT_DB_HOST, DATAORBIT_DB_PORT, DATAORBIT_DB_USER.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd -P)"
# shellcheck source=lib/common.sh
. "$SCRIPT_DIR/lib/common.sh"

[ $# -eq 3 ] || die "usage: scripts/restore.sh <backup-directory> <target-database> <target-storage-root>"
require_command psql
require_command pg_restore
require_command tar
require_password
BACKUP="$(real_dir "$1")"
TARGET_DB="$2"
for f in database.dump storage.tar manifest.txt SHA256SUMS; do
    [ -f "$BACKUP/$f" ] || die "$BACKUP is not a complete backup set: $f is missing"
done

note "Checking the backup set's checksums"
while read -r expected name; do
    [ "$(sha256_of "$BACKUP/$name")" = "$expected" ] || die "$name does not match SHA256SUMS; the backup set is damaged"
done <"$BACKUP/SHA256SUMS"

mkdir -p "$3"
TARGET_ROOT="$(real_dir "$3")"
[ -z "$(ls -A "$TARGET_ROOT")" ] || die "the target storage root $TARGET_ROOT is not empty; restore only into a new, empty directory"
tables="$(db_value "$TARGET_DB" "SELECT count(*) FROM pg_tables WHERE schemaname NOT IN ('pg_catalog', 'information_schema')")" \
    || die "cannot connect to database $TARGET_DB; create it first (see the usage notes in this script)"
[ "$tables" = "0" ] || die "database $TARGET_DB already has $tables tables; restore only into a new, empty database"

trap release_ownership_lock EXIT
take_ownership_lock "$TARGET_DB"

note "Restoring the database into ${TARGET_DB}"
pg_restore -h "$DATAORBIT_DB_HOST" -p "$DATAORBIT_DB_PORT" -U "$DATAORBIT_DB_USER" -d "$TARGET_DB" \
    --no-owner --no-privileges --exit-on-error "$BACKUP/database.dump"

note "Restoring the storage root into ${TARGET_ROOT}"
tar -C "$TARGET_ROOT" -xpf "$BACKUP/storage.tar"

release_ownership_lock
trap - EXIT

"$SCRIPT_DIR/verify-restore.sh" "$TARGET_DB" "$TARGET_ROOT"
note "Restore complete. Backup taken at $(sed -n 's/^backup_time_utc: //p' "$BACKUP/manifest.txt")."
if [ -n "${DATAORBIT_COMPOSE_TOOLS:-}" ]; then
    echo "Start the deployment on the restored data with: docker compose ... up -d (deploy/README.md)"
else
    echo "Start the backend on the restored copy with:"
    echo "  DATAORBIT_STORAGE_ROOT=$TARGET_ROOT java -jar backend/dataorbit-app/target/dataorbit-app-<version>.jar \\"
    echo "    --spring.datasource.url=jdbc:postgresql://${DATAORBIT_DB_HOST}:${DATAORBIT_DB_PORT}/${TARGET_DB}"
fi
