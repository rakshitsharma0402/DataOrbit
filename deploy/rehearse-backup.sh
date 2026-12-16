#!/usr/bin/env bash
# Backup and restore rehearsal of the Compose package (book 7.9, issue #126): puts data into a running
# stack (a registered CSV version, a quarantined upload, a completed export), stops the API, takes a
# backup with the tools service, restores it into a NEW deployment (its own volumes and ports, Compose
# project "dataorbit-rehearsal"), where restore.sh verifies every stored object, then starts the new
# deployment and reads the version back through the proxy. The original stack is started again; the
# rehearsal deployment is removed at the end.
#
# Usage (from the repository root, with the stack up):  deploy/rehearse-backup.sh deploy/.env
# Needs: docker compose, python3. Signs in with the deployment's admin_password secret.
set -euo pipefail

ENV_FILE="$(cd "$(dirname "$1")" && pwd -P)/$(basename "$1")"
DEPLOY_DIR="$(cd "$(dirname "$0")" && pwd -P)"
value() { sed -n "s/^$1=//p" "$ENV_FILE" | tail -n 1; }
HOSTNAME_="$(value DATAORBIT_HOSTNAME)"
HTTPS_PORT="$(value DATAORBIT_HTTPS_PORT)"; HTTPS_PORT="${HTTPS_PORT:-443}"
HTTP_PORT="$(value DATAORBIT_HTTP_PORT)"; HTTP_PORT="${HTTP_PORT:-80}"
SECRETS="$(value DATAORBIT_SECRETS_DIR)"; SECRETS="${SECRETS:-./secrets}"
case "$SECRETS" in /*) ;; *) SECRETS="$DEPLOY_DIR/$SECRETS" ;; esac
ADMIN="$(value DATAORBIT_ADMIN_USERNAME)"; ADMIN="${ADMIN:-admin}"

WORK="$(mktemp -d)"
# The tools container runs as uid 10001; this throwaway directory receives the backup set.
mkdir "$WORK/backups" && chmod 777 "$WORK/backups"
REHEARSAL_PORT=$((HTTPS_PORT + 1000))
{
    grep -v -E '^(DATAORBIT_PUBLIC_ORIGIN|DATAORBIT_HTTPS_PORT|DATAORBIT_HTTP_PORT|DATAORBIT_BACKUP_DIR|DATAORBIT_SECRETS_DIR)=' "$ENV_FILE"
    echo "DATAORBIT_PUBLIC_ORIGIN=https://$HOSTNAME_:$REHEARSAL_PORT"
    echo "DATAORBIT_HTTPS_PORT=$REHEARSAL_PORT"
    echo "DATAORBIT_HTTP_PORT=$((HTTP_PORT + 1000))"
    echo "DATAORBIT_BACKUP_DIR=$WORK/backups"
    echo "DATAORBIT_SECRETS_DIR=$SECRETS"
} >"$WORK/rehearsal.env"
ORIGINAL=(docker compose -f "$DEPLOY_DIR/compose.yaml" --env-file "$ENV_FILE")
BACKUP_RUN=(docker compose -f "$DEPLOY_DIR/compose.yaml" --env-file "$WORK/rehearsal.env")
REHEARSAL=(docker compose -p dataorbit-rehearsal -f "$DEPLOY_DIR/compose.yaml" --env-file "$WORK/rehearsal.env")
cleanup() {
    "${REHEARSAL[@]}" down -v >/dev/null 2>&1 || true
    # The backup set belongs to the tools container's user, which the host user may not be: remove
    # it from inside that container.
    "${BACKUP_RUN[@]}" --profile tools run --rm --no-deps --entrypoint sh tools -c 'rm -rf /backups/*' \
        >/dev/null 2>&1 || true
    rm -rf "$WORK"
}
trap cleanup EXIT

# client.py <https-port> <ca-file> seed|read : signs in, then seeds data or reads the version back.
cat >"$WORK/client.py" <<'PY'
import hashlib, json, ssl, sys, time, urllib.error, urllib.request
host, port, ca, admin, password_file, mode = sys.argv[1:7]
base = f"https://{host}:{port}"
ctx = ssl.create_default_context(cafile=ca)
GOOD = b"id,name,amount\n1,Ada,10.5\n2,Grace,20\n"
state = {}
def call(method, path, json_body=None, raw=None, extra=None):
    headers = {"Origin": base, **state.get("auth", {}), **(extra or {})}
    data = None
    if json_body is not None:
        headers["Content-Type"], data = "application/json", json.dumps(json_body).encode()
    elif raw is not None:
        headers["Content-Type"], data = "application/octet-stream", raw
    request = urllib.request.Request(base + path, data=data, method=method, headers=headers)
    try:
        with urllib.request.urlopen(request, context=ctx) as response:
            return response.status, response.read(), response.headers
    except urllib.error.HTTPError as e:
        sys.exit(f"{method} {path}: HTTP {e.code} {e.read()[:300]!r}")
_, body, headers = call("POST", "/api/v2/session", {"username": admin, "password": open(password_file).read().strip()})
session = json.loads(body)
state["auth"] = {"Cookie": headers.get_all("Set-Cookie")[0].split(";")[0], "X-CSRF-Token": session["csrfToken"]}
ws = f"/api/v2/workspaces/{session['workspaces'][0]['workspaceId']}"
def wait(path, done):
    for _ in range(120):
        item = json.loads(call("GET", path)[1])
        if done(item):
            return item
        time.sleep(1)
    sys.exit(f"timed out waiting for {path}")
def ingest(name, asset, content):
    request = json.loads(call("POST", f"{ws}/ingestion-requests", {"connectorId": "file-upload",
        "originalFilename": name, "targetAssetName": asset, "declaredSizeBytes": len(content)})[1])["requestId"]
    call("PUT", f"{ws}/ingestion-requests/{request}/content", raw=content,
         extra={"X-Content-SHA256": hashlib.sha256(content).hexdigest()})
    call("POST", f"{ws}/ingestion-requests/{request}/submit")
    return wait(f"{ws}/ingestion-requests/{request}", lambda r: r["disposition"] != "NONE")["disposition"]
def version_of(asset_name):
    assets = json.loads(call("GET", f"{ws}/assets?q={asset_name}")[1])["items"]
    return next(a for a in assets if a["name"] == asset_name)["assetId"]
if mode == "seed":
    assert ingest("people.csv", "rehearsal-people", GOOD) == "REGISTERED"
    assert ingest("broken.csv", "rehearsal-broken", b"id,name\n1,Ada,extra\n") == "QUARANTINED"
    asset = version_of("rehearsal-people")
    export = json.loads(call("POST", f"{ws}/assets/{asset}/versions/1/exports", {"destination": "FILE"})[1])["exportId"]
    assert wait(f"{ws}/exports/{export}", lambda e: e["state"] != "REQUESTED")["state"] == "COMPLETED"
    print("seeded: a registered version, a quarantined upload and a completed export")
else:
    asset = version_of("rehearsal-people")
    _, content, headers = call("GET", f"{ws}/assets/{asset}/versions/1/content")
    assert content == GOOD and headers["X-Content-SHA256"] == hashlib.sha256(GOOD).hexdigest(), "restored bytes differ"
    print("read back: the restored version has the original bytes and SHA-256")
PY
# root_ca <file> <compose command...>: copies the deployment's local CA root (DATAORBIT_TLS=internal).
root_ca() { local file="$WORK/$1"; shift; "$@" cp web:/data/caddy/pki/authorities/local/root.crt "$file" >/dev/null 2>&1; echo "$file"; }
note() { echo "==> $*"; }

note "Seeding data through the proxy"
python3 "$WORK/client.py" "$HOSTNAME_" "$HTTPS_PORT" "$(root_ca original.crt "${ORIGINAL[@]}")" "$ADMIN" "$SECRETS/admin_password" seed

note "Stopping the API and taking a backup"
"${ORIGINAL[@]}" stop api
"${BACKUP_RUN[@]}" --profile tools run --rm tools backup.sh /backups
SET="$(ls "$WORK/backups" | grep '^dataorbit-backup-' | tail -n 1)"
"${ORIGINAL[@]}" up -d --no-build --wait --wait-timeout 240 api

note "Restoring into a new deployment"
"${REHEARSAL[@]}" up -d --no-build --wait db
"${REHEARSAL[@]}" --profile tools run --rm tools restore.sh "/backups/$SET" dataorbit /var/lib/dataorbit/storage
"${REHEARSAL[@]}" up -d --no-build --wait --wait-timeout 240

note "Reading the restored data back through the new deployment's proxy"
python3 "$WORK/client.py" "$HOSTNAME_" "$REHEARSAL_PORT" "$(root_ca rehearsal.crt "${REHEARSAL[@]}")" "$ADMIN" "$SECRETS/admin_password" read
note "Backup and restore rehearsal passed."
