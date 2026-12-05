#!/usr/bin/env bash
# OPS-01 check: the database and the bytes of a DataOrbit installation agree. Every STORED or
# QUARANTINED dataset's retained object must exist under the storage root, as a regular file reached
# without symlinks, with its recorded size and SHA-256. Run it on a restored copy (restore.sh does) or
# on a stopped installation. Read-only: it changes nothing.
#
# Usage: scripts/verify-restore.sh <database> <storage-root>
# Needs: DATAORBIT_DB_PASSWORD. Optional: DATAORBIT_DB_HOST, DATAORBIT_DB_PORT, DATAORBIT_DB_USER.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd -P)"
# shellcheck source=lib/common.sh
. "$SCRIPT_DIR/lib/common.sh"

[ $# -eq 2 ] || die "usage: scripts/verify-restore.sh <database> <storage-root>"
require_command psql
require_password
DB_NAME="$1"
ROOT="$(real_dir "$2")"

note "Checking retained objects of ${DB_NAME} under ${ROOT}"
checked=0
failed=0
ROWS="$(mktemp)"
trap 'rm -f "$ROWS"' EXIT
db_psql "$DB_NAME" -t -A -F '|' -c "
    SELECT dataset_id, disposition, retained_provider, retained_object_key, size_bytes, sha256
    FROM datasets WHERE disposition IN ('STORED', 'QUARANTINED') ORDER BY dataset_id" >"$ROWS"

while IFS='|' read -r id disposition provider key size sha; do
    [ -n "$id" ] || continue
    checked=$((checked + 1))
    problem=""
    case "/$key/" in
        *//* | */./* | */../*) problem="object key is not a plain relative path" ;;
    esac
    if [ -z "$problem" ] && [ "$provider" != "$DATAORBIT_LOCAL_PROVIDER" ]; then
        problem="unknown storage provider '$provider'"
    fi
    file="$ROOT/$key"
    if [ -z "$problem" ]; then
        if [ ! -e "$file" ]; then
            problem="retained object is missing"
        elif [ -L "$file" ] || [ ! -f "$file" ]; then
            problem="retained object is not a regular file"
        elif [ "$(real_dir "$(dirname "$file")")" != "$(dirname "$file")" ]; then
            problem="retained object is reached through a symlink"
        elif [ "$(size_of "$file")" != "$size" ]; then
            problem="size $(size_of "$file") does not match the recorded $size"
        elif [ "$(sha256_of "$file")" != "$sha" ]; then
            problem="SHA-256 does not match the recorded value"
        fi
    fi
    if [ -n "$problem" ]; then
        failed=$((failed + 1))
        echo "MISMATCH dataset $id ($disposition): $problem" >&2
    else
        echo "ok       dataset $id ($disposition, $size bytes)"
    fi
done <"$ROWS"

echo "checked $checked retained objects: $((checked - failed)) match, $failed do not"
[ "$failed" -eq 0 ] || die "the database and the bytes do not agree"
