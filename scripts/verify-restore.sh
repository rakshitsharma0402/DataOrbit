#!/usr/bin/env bash
# OPS-01 check: the database and the bytes of a DataOrbit installation agree. Every object the database
# says exists must be under the storage root, as a regular file reached without symlinks, with its
# recorded size and SHA-256: on a V1 database every STORED or QUARANTINED dataset's retained object; on a
# v2 database every available asset version, quarantined or staged upload and completed export (a
# deleted version is checked when its bytes are still there). Run it on a restored copy (restore.sh
# does) or on a stopped installation. Read-only: it changes nothing.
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

if [ "$(db_value "$DB_NAME" "SELECT to_regclass('datasets') IS NOT NULL")" = "t" ]; then
    note "Checking retained objects of V1 database ${DB_NAME} under ${ROOT}"
    QUERY="
    SELECT 'dataset ' || dataset_id || ' (' || disposition || ')', 'required', retained_provider,
           retained_object_key, size_bytes, sha256
    FROM datasets WHERE disposition IN ('STORED', 'QUARANTINED') ORDER BY dataset_id"
else
    note "Checking stored objects of ${DB_NAME} under ${ROOT}"
    # Every object the database says exists: available versions, quarantined uploads, staged uploads
    # still waiting for their job, and completed exports. A deleted version keeps its bytes until its
    # purge, which may already have removed them: checked when present, noted when missing.
    QUERY="
    SELECT 'version ' || version_id || ' (' || state || ')',
           CASE state WHEN 'AVAILABLE' THEN 'required' ELSE 'optional' END,
           storage_provider, storage_object_key, size_bytes, sha256
    FROM catalog_asset_versions WHERE state IN ('AVAILABLE', 'DELETED')
    UNION ALL
    SELECT 'quarantined upload ' || request_id, 'required', quarantine_provider, quarantine_object_key,
           size_bytes, sha256
    FROM ingestion_requests WHERE disposition = 'QUARANTINED'
    UNION ALL
    SELECT 'staged upload ' || request_id, 'required', staged_provider, staged_object_key, size_bytes, sha256
    FROM ingestion_requests WHERE disposition = 'NONE' AND upload_state = 'STAGED'
    UNION ALL
    SELECT 'export ' || export_id, 'required', storage_provider, storage_object_key, size_bytes, sha256
    FROM delivery_exports WHERE state = 'COMPLETED'
    ORDER BY 1"
fi
checked=0
failed=0
noted=0
ROWS="$(mktemp)"
trap 'rm -f "$ROWS"' EXIT
db_psql "$DB_NAME" -t -A -F '|' -c "$QUERY" >"$ROWS"

while IFS='|' read -r label need provider key size sha; do
    [ -n "$label" ] || continue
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
        if [ ! -e "$file" ] && [ ! -L "$file" ]; then
            problem="missing"
        elif [ -L "$file" ] || [ ! -f "$file" ]; then
            problem="not a regular file"
        elif [ "$(real_dir "$(dirname "$file")")" != "$(dirname "$file")" ]; then
            problem="reached through a symlink"
        elif [ "$(size_of "$file")" != "$size" ]; then
            problem="size $(size_of "$file") does not match the recorded $size"
        elif [ "$(sha256_of "$file")" != "$sha" ]; then
            problem="SHA-256 does not match the recorded value"
        fi
    fi
    if [ "$problem" = "missing" ] && [ "$need" = "optional" ]; then
        noted=$((noted + 1))
        echo "note     $label: missing; its purge may already have removed it"
    elif [ -n "$problem" ]; then
        failed=$((failed + 1))
        echo "MISMATCH $label: $problem" >&2
    else
        echo "ok       $label ($size bytes)"
    fi
done <"$ROWS"

echo "checked $checked stored objects: $((checked - failed - noted)) match, $failed do not, $noted deleted and already gone"
[ "$failed" -eq 0 ] || die "the database and the bytes do not agree"
