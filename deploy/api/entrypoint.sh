#!/bin/bash
# Reads secrets from files (Docker Compose secrets) into the settings the backend expects, then starts
# it as PID 1 so it receives SIGTERM and shuts down gracefully. A secret is never baked into the image.
set -euo pipefail
if [ -n "${DATAORBIT_DB_PASSWORD_FILE:-}" ]; then
    [ -r "$DATAORBIT_DB_PASSWORD_FILE" ] || { echo "dataorbit: DATAORBIT_DB_PASSWORD_FILE is not readable" >&2; exit 1; }
    DATAORBIT_DB_PASSWORD="$(cat "$DATAORBIT_DB_PASSWORD_FILE")"
    export DATAORBIT_DB_PASSWORD
fi
exec java -jar /opt/dataorbit/dataorbit.jar "$@"
