#!/bin/bash
# Entry point of the tools container: reads the database password from its Compose secret and runs one
# of the backup scripts. Usage (from the repository root):
#   docker compose -f deploy/compose.yaml --env-file deploy/.env --profile tools run --rm tools <command> [arguments]
# Commands: backup.sh /backups | restore.sh /backups/<set> <database> <storage-root> |
#           verify-restore.sh <database> <storage-root> | verify-migration.sh <database> <storage-root>
set -euo pipefail
if [ -n "${DATAORBIT_DB_PASSWORD_FILE:-}" ]; then
    [ -r "$DATAORBIT_DB_PASSWORD_FILE" ] || { echo "dataorbit: the db_password secret is not readable" >&2; exit 1; }
    DATAORBIT_DB_PASSWORD="$(cat "$DATAORBIT_DB_PASSWORD_FILE")"
    export DATAORBIT_DB_PASSWORD
fi
[ $# -ge 1 ] || { sed -n '2,6p' "$0" >&2; exit 2; }
command="$1"
shift
case "$command" in
    backup.sh | restore.sh | verify-restore.sh | verify-migration.sh) ;;
    *) echo "dataorbit: unknown command '$command'" >&2; sed -n '2,6p' "$0" >&2; exit 2 ;;
esac
exec "/opt/dataorbit/scripts/$command" "$@"
