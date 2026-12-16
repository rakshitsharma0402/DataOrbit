#!/usr/bin/env bash
# Deployment checks of the Compose package (ADR-0013, issue #126) against a running stack: plain HTTP
# only redirects to HTTPS, the API is served over TLS with HSTS, only the web container publishes
# ports, every container runs as an unprivileged user, the session cookie is Secure, another origin is
# refused and /api/v1 is retired. Read-only apart from one sign-in.
#
# Usage (from the repository root, with the stack up):
#   deploy/smoke-test.sh deploy/.env
# Needs: docker compose, curl. Uses the admin_password secret of the deployment to sign in.
set -euo pipefail

ENV_FILE="${1:?usage: deploy/smoke-test.sh <env-file>}"
DEPLOY_DIR="$(cd "$(dirname "$0")" && pwd -P)"
COMPOSE=(docker compose -f "$DEPLOY_DIR/compose.yaml" --env-file "$ENV_FILE")
value() { sed -n "s/^$1=//p" "$ENV_FILE" | tail -n 1; }
HOSTNAME_="$(value DATAORBIT_HOSTNAME)"
ORIGIN="$(value DATAORBIT_PUBLIC_ORIGIN)"
HTTP_PORT="$(value DATAORBIT_HTTP_PORT)"; HTTP_PORT="${HTTP_PORT:-80}"
HTTPS_PORT="$(value DATAORBIT_HTTPS_PORT)"; HTTPS_PORT="${HTTPS_PORT:-443}"
SECRETS="$(value DATAORBIT_SECRETS_DIR)"; SECRETS="${SECRETS:-./secrets}"
case "$SECRETS" in /*) ;; *) SECRETS="$DEPLOY_DIR/$SECRETS" ;; esac
ADMIN="$(value DATAORBIT_ADMIN_USERNAME)"; ADMIN="${ADMIN:-admin}"

failures=0
pass() { echo "ok    $1"; }
fail() { echo "FAIL  $1" >&2; failures=$((failures + 1)); }
check() { if eval "$2"; then pass "$1"; else fail "$1"; fi; }

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
# Trust the deployment's certificate: Caddy's local CA for DATAORBIT_TLS=internal, else the system's.
CURL=(curl -s --max-time 20 --resolve "$HOSTNAME_:$HTTPS_PORT:127.0.0.1")
if [ "$(value DATAORBIT_TLS)" != "files" ]; then
    "${COMPOSE[@]}" cp web:/data/caddy/pki/authorities/local/root.crt "$WORK/root.crt" >/dev/null 2>&1
    CURL+=(--cacert "$WORK/root.crt")
fi
HTTPS="https://$HOSTNAME_:$HTTPS_PORT"

redirect="$(curl -s -o /dev/null -w '%{http_code} %{redirect_url}' "http://127.0.0.1:$HTTP_PORT/catalog?x=1")"
check "plain HTTP answers 308 to $ORIGIN" '[ "$redirect" = "308 $ORIGIN/catalog?x=1" ]'

headers="$("${CURL[@]}" -D - -o "$WORK/version.json" "$HTTPS/api/v2/version")"
check "the API answers over TLS with a certificate the client trusts" 'grep -q "^HTTP/[0-9.]* 200" <<<"$headers"'
check "HSTS is sent" 'grep -qi "^strict-transport-security: max-age=" <<<"$headers"'
check "the web application is served" '"${CURL[@]}" "$HTTPS/" | grep -q "<title>DataOrbit</title>"'

for service in api db; do
    check "$service publishes no port" '[ -z "$("${COMPOSE[@]}" ps --format "{{.Publishers}}" "$service" | grep -o "PublishedPort:[1-9]")" ]'
done
for service in web api db; do
    uid="$("${COMPOSE[@]}" exec -T "$service" id -u)"
    check "$service runs as an unprivileged user (uid $uid)" '[ "$uid" != "0" ]'
done

password="$(cat "$SECRETS/admin_password")"
body="{\"username\":\"$ADMIN\",\"password\":\"$password\"}"
signin="$("${CURL[@]}" -D - -o /dev/null -H "Origin: $ORIGIN" -H 'Content-Type: application/json' \
    --data-binary "$body" "$HTTPS/api/v2/session")"
check "signing in sets a Secure, HttpOnly session cookie" \
    'grep -i "^set-cookie: DATAORBIT_SESSION=" <<<"$signin" | grep -qi "; Secure" && grep -i "^set-cookie: DATAORBIT_SESSION=" <<<"$signin" | grep -qi "HttpOnly"'
other="$("${CURL[@]}" -o /dev/null -w '%{http_code}' -H 'Origin: https://elsewhere.example' \
    -H 'Content-Type: application/json' --data-binary "$body" "$HTTPS/api/v2/session")"
check "a request from another origin is refused (403)" '[ "$other" = "403" ]'
retired="$("${CURL[@]}" -o /dev/null -w '%{http_code}' "$HTTPS/api/v1/datasets")"
check "/api/v1 is retired (410)" '[ "$retired" = "410" ]'

[ "$failures" -eq 0 ] || { echo "$failures deployment checks failed" >&2; exit 1; }
echo "All deployment checks passed."
