# Shared helpers for the DataOrbit operations scripts (backup.sh, restore.sh, verify-restore.sh).
# Sourced, not run. Works with the bash 3.2 that macOS ships and with bash 5 on Linux.

# Connection settings. Defaults match docs/setup.md; override with the environment variables below.
DATAORBIT_DB_HOST="${DATAORBIT_DB_HOST:-127.0.0.1}"
DATAORBIT_DB_PORT="${DATAORBIT_DB_PORT:-5432}"
DATAORBIT_DB_USER="${DATAORBIT_DB_USER:-dataorbit}"

# The runtime ownership advisory-lock key (ADR-0002, RuntimeOwnership.LOCK_KEY): the bytes of "DataOrb1".
DATAORBIT_LOCK_KEY=4927347428613579313

# The only storage provider in V1 (storage-local ObjectPaths.PROVIDER).
DATAORBIT_LOCAL_PROVIDER=local

die() {
    echo "error: $*" >&2
    exit 1
}

note() {
    echo "==> $*"
}

require_command() {
    command -v "$1" >/dev/null 2>&1 || die "$1 is not installed or not on PATH"
}

require_password() {
    [ -n "${DATAORBIT_DB_PASSWORD:-}" ] || die "set DATAORBIT_DB_PASSWORD (the password of role ${DATAORBIT_DB_USER})"
    export PGPASSWORD="$DATAORBIT_DB_PASSWORD"
}

# psql against database $1 with the remaining arguments; no ~/.psqlrc, stop on the first error.
db_psql() {
    local database="$1"
    shift
    psql -X -q -v ON_ERROR_STOP=1 -h "$DATAORBIT_DB_HOST" -p "$DATAORBIT_DB_PORT" -U "$DATAORBIT_DB_USER" -d "$database" "$@"
}

# One value from a query, unaligned and without headers.
db_value() {
    db_psql "$1" -t -A -c "$2"
}

sha256_of() {
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$1" | cut -d ' ' -f 1
    else
        shasum -a 256 "$1" | cut -d ' ' -f 1
    fi
}

size_of() {
    wc -c <"$1" | tr -d ' '
}

# Absolute, symlink-free path of an existing directory.
real_dir() {
    (cd "$1" 2>/dev/null && pwd -P) || die "not a directory: $1"
}

# Takes the runtime ownership lock of database $1 on a psql session kept open in the background, so
# the backend cannot run, or start, while the lock is held. Fails if the backend is running.
# release_ownership_lock (or the EXIT trap that calls it) ends the session, which releases the lock.
LOCK_DIR=""
LOCK_PID=""
take_ownership_lock() {
    local database="$1" answer="" waited=0
    LOCK_DIR="$(mktemp -d)"
    mkfifo "$LOCK_DIR/in"
    db_psql "$database" -t -A <"$LOCK_DIR/in" >"$LOCK_DIR/out" 2>&1 &
    LOCK_PID=$!
    exec 3>"$LOCK_DIR/in"
    echo "SELECT pg_try_advisory_lock(${DATAORBIT_LOCK_KEY});" >&3
    while [ -z "$answer" ] && [ "$waited" -lt 100 ]; do
        sleep 0.1
        waited=$((waited + 1))
        answer="$(head -n 1 "$LOCK_DIR/out" 2>/dev/null || true)"
    done
    case "$answer" in
        t) return 0 ;;
        f) die "the DataOrbit backend is running on database ${database} (it holds the runtime ownership lock). Stop it first, then run this again." ;;
        *) die "could not take the runtime ownership lock on ${database}: ${answer:-no answer from PostgreSQL}" ;;
    esac
}

release_ownership_lock() {
    if [ -n "$LOCK_PID" ]; then
        echo '\q' >&3 2>/dev/null || true
        exec 3>&- 2>/dev/null || true
        wait "$LOCK_PID" 2>/dev/null || true
        LOCK_PID=""
    fi
    if [ -n "$LOCK_DIR" ]; then
        rm -rf "$LOCK_DIR"
        LOCK_DIR=""
    fi
}
