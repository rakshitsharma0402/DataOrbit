#!/usr/bin/env bash
# Checks a database that the V1 data migration (V24) upgraded against its v1_archive_* tables and its
# storage root (specification 07, section 6): row counts, dispositions, job state mapping, the size and
# SHA-256 of every migrated version and quarantined object, the objects of pending maintenance tasks,
# and that no two versions share an object. Read-only: it changes nothing, and it never repairs a row
# or an object. A mismatch means: stop, restore the V1 backup (docs/design/v2/07-v1-migration.md).
#
# Usage: scripts/verify-migration.sh <database> <storage-root>
# Needs: DATAORBIT_DB_PASSWORD. Optional: DATAORBIT_DB_HOST, DATAORBIT_DB_PORT, DATAORBIT_DB_USER.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd -P)"
# shellcheck source=lib/common.sh
. "$SCRIPT_DIR/lib/common.sh"

[ $# -eq 2 ] || die "usage: scripts/verify-migration.sh <database> <storage-root>"
require_command psql
require_password
DB_NAME="$1"
ROOT="$(real_dir "$2")"

[ "$(db_value "$DB_NAME" "SELECT to_regclass('v1_archive_datasets') IS NOT NULL")" = "t" ] \
    || die "${DB_NAME} has no v1_archive_datasets table: it was not migrated from V1"

failed=0
mismatch() {
    failed=$((failed + 1))
    echo "MISMATCH $*" >&2
}

# --- Rows -----------------------------------------------------------------------------------------
note "Comparing migrated rows with the V1 archive"
compare() {
    # compare <what> <sql for the V1 side> <sql for the v2 side>
    v1="$(db_value "$DB_NAME" "$2")"
    v2="$(db_value "$DB_NAME" "$3")"
    if [ "$v1" = "$v2" ]; then
        echo "ok       $1: $v1"
    else
        mismatch "$1: V1 $v1, v2 $v2"
    fi
}
compare "requests" "SELECT count(*) FROM v1_archive_datasets" \
    "SELECT count(*) FROM ingestion_requests WHERE migrated_from_v1"
compare "dispositions" \
    "SELECT coalesce(string_agg(d || '=' || n, ' ' ORDER BY d), 'none') FROM (SELECT CASE disposition WHEN 'STORED' THEN 'REGISTERED' ELSE disposition END d, count(*) n FROM v1_archive_datasets GROUP BY 1) x" \
    "SELECT coalesce(string_agg(d || '=' || n, ' ' ORDER BY d), 'none') FROM (SELECT CASE WHEN r.disposition = 'EXPIRED' AND a.disposition = 'QUARANTINED' THEN 'QUARANTINED' ELSE r.disposition END d, count(*) n FROM ingestion_requests r JOIN v1_archive_datasets a ON a.dataset_id = r.request_id WHERE r.migrated_from_v1 GROUP BY 1) x"
# A quarantine whose expiry was due runs out at v2's first maintenance pass, as it would have in V1:
# such a request counts as QUARANTINED above and is listed here.
expired="$(db_value "$DB_NAME" "SELECT count(*) FROM ingestion_requests r JOIN v1_archive_datasets a ON a.dataset_id = r.request_id WHERE r.migrated_from_v1 AND r.disposition = 'EXPIRED' AND a.disposition = 'QUARANTINED'")"
echo "note     quarantined in V1 and expired since the migration: $expired"
compare "versions" "SELECT count(*) FROM v1_archive_datasets WHERE disposition = 'STORED'" \
    "SELECT count(*) FROM catalog_asset_versions v JOIN ingestion_requests r ON r.result_version_id = v.version_id WHERE r.migrated_from_v1"
compare "assets" "SELECT count(*) FROM v1_archive_datasets WHERE disposition = 'STORED'" \
    "SELECT count(DISTINCT v.asset_id) FROM catalog_asset_versions v JOIN ingestion_requests r ON r.result_version_id = v.version_id WHERE r.migrated_from_v1"
compare "jobs" "SELECT count(*) FROM v1_archive_processing_jobs" \
    "SELECT count(*) FROM execution_jobs WHERE job_id IN (SELECT job_id FROM v1_archive_processing_jobs)"
compare "attempts" "SELECT count(*) FROM v1_archive_processing_jobs" \
    "SELECT count(*) FROM execution_job_attempts WHERE job_id IN (SELECT job_id FROM v1_archive_processing_jobs)"
compare "events" "SELECT count(*) FROM v1_archive_processing_events" \
    "SELECT (SELECT count(*) FROM execution_job_events WHERE event_id IN (SELECT event_id FROM v1_archive_processing_events)) + (SELECT count(*) FROM ingestion_v1_events)"
compare "tasks" "SELECT count(*) FROM v1_archive_maintenance_tasks" \
    "SELECT count(*) FROM execution_maintenance_tasks WHERE task_id IN (SELECT task_id FROM v1_archive_maintenance_tasks)"
compare "job states off the mapping" "SELECT 0" \
    "SELECT count(*) FROM v1_archive_processing_jobs j JOIN execution_jobs x ON x.job_id = j.job_id WHERE x.state IS DISTINCT FROM CASE WHEN j.state = 'COMPLETED' THEN 'SUCCEEDED' WHEN j.state = 'FAILED' AND NOT j.retry_blocked THEN 'FAILED' ELSE 'RECOVERY_REQUIRED' END"
compare "objects shared by two versions" "SELECT 0" \
    "SELECT count(*) FROM (SELECT 1 FROM catalog_asset_versions GROUP BY storage_provider, storage_object_key HAVING count(*) > 1) x"

# --- Objects --------------------------------------------------------------------------------------
note "Checking stored objects under ${ROOT}"
ROWS="$(mktemp)"
trap 'rm -f "$ROWS"' EXIT
# what|provider|key|size (empty: not recorded)|sha256
db_psql "$DB_NAME" -t -A -F '|' -c "
    SELECT 'version ' || v.version_id, v.storage_provider, v.storage_object_key, v.size_bytes, v.sha256
    FROM catalog_asset_versions v JOIN ingestion_requests r ON r.result_version_id = v.version_id
    WHERE r.migrated_from_v1 AND v.state = 'AVAILABLE'
    UNION ALL
    SELECT 'quarantined request ' || request_id, quarantine_provider, quarantine_object_key, size_bytes, sha256
    FROM ingestion_requests WHERE migrated_from_v1 AND disposition = 'QUARANTINED'
    UNION ALL
    SELECT 'task ' || t.task_id, t.target_provider, t.target_object_key, NULL, t.expected_sha256
    FROM execution_maintenance_tasks t
    WHERE t.task_id IN (SELECT task_id FROM v1_archive_maintenance_tasks) AND t.state IN ('PENDING', 'RETRY_PENDING')
    ORDER BY 1" >"$ROWS"

checked=0
while IFS='|' read -r what provider key size sha; do
    [ -n "$what" ] || continue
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
            problem="object is missing"
        elif [ -L "$file" ] || [ ! -f "$file" ]; then
            problem="object is not a regular file"
        elif [ "$(real_dir "$(dirname "$file")")" != "$(dirname "$file")" ]; then
            problem="object is reached through a symlink"
        elif [ -n "$size" ] && [ "$(size_of "$file")" != "$size" ]; then
            problem="size $(size_of "$file") does not match the recorded $size"
        elif [ "$(sha256_of "$file")" != "$sha" ]; then
            problem="SHA-256 does not match the recorded value"
        fi
    fi
    if [ -n "$problem" ]; then
        mismatch "$what: $problem"
    else
        echo "ok       $what"
    fi
done <"$ROWS"

note "Checked ${checked} objects"
if [ "$failed" -gt 0 ]; then
    die "${failed} checks failed. Change nothing; restore the V1 backup and investigate (docs/design/v2/07-v1-migration.md)."
fi
note "The migration of ${DB_NAME} matches its V1 archive and its storage root"
