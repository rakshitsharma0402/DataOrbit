#!/usr/bin/env python3
"""Failure drills of book section 8.8 against a running Compose stack (issue #127).

Each drill breaks one thing in the real deployment (the database, the API process, the storage
volume, the network during an upload, a stored object), then checks that DataOrbit answers safely
while it is broken and recovers, or flags the damage, once it is mended. Results are printed as
"PASS <drill>: <what was seen>"; any FAIL ends with exit code 1.

Usage (from the repository root, with the stack up and no other work running on it):
    python3 deploy/failure-drills.py deploy/.env
Needs: docker compose, Python 3.10+. Signs in with the deployment's admin_password secret. The drills
leave a few assets named drill-*-<run> in the first workspace and mend everything they break.
"""
import hashlib
import http.client
import json
import os
import socket
import ssl
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request

ENV_FILE = sys.argv[1] if len(sys.argv) > 1 else sys.exit("usage: failure-drills.py <env-file>")
DEPLOY = os.path.dirname(os.path.abspath(__file__))


def setting(name, default=None):
    value = default
    with open(ENV_FILE) as env:
        for line in env:
            if line.startswith(name + "="):
                value = line.split("=", 1)[1].strip()
    return value


COMPOSE = ["docker", "compose", "-f", os.path.join(DEPLOY, "compose.yaml"), "--env-file", ENV_FILE]
HOST = setting("DATAORBIT_HOSTNAME", "localhost")
PORT = int(setting("DATAORBIT_HTTPS_PORT", "443"))
ORIGIN = setting("DATAORBIT_PUBLIC_ORIGIN")
SECRETS = setting("DATAORBIT_SECRETS_DIR", "./secrets")
SECRETS = SECRETS if os.path.isabs(SECRETS) else os.path.join(DEPLOY, SECRETS)
ADMIN = setting("DATAORBIT_ADMIN_USERNAME", "admin")
STORAGE = "/var/lib/dataorbit/storage"
BASE = f"https://{HOST}:{PORT}"

work = tempfile.mkdtemp()
ca = os.path.join(work, "root.crt")
if setting("DATAORBIT_TLS", "internal") != "files":
    subprocess.run(COMPOSE + ["cp", "web:/data/caddy/pki/authorities/local/root.crt", ca], check=True,
                   capture_output=True)
    CONTEXT = ssl.create_default_context(cafile=ca)
else:
    CONTEXT = ssl.create_default_context()

failures = []
RUN = format(int(time.time()), "x")


def named(asset):
    """A per-run asset name, so the drills can run again on the same stack."""
    return f"{asset}-{RUN}"


def result(ok, drill, seen):
    print(("PASS " if ok else "FAIL ") + drill + ": " + seen, flush=True)
    if not ok:
        failures.append(drill)


def compose(*args, check=True):
    return subprocess.run(COMPOSE + list(args), check=check, capture_output=True, text=True).stdout


state = {}


def call(method, path, body=None, raw=None, headers=None, timeout=60):
    all_headers = {"Origin": ORIGIN, **state.get("auth", {}), **(headers or {})}
    data = None
    if body is not None:
        all_headers["Content-Type"], data = "application/json", json.dumps(body).encode()
    elif raw is not None:
        all_headers["Content-Type"], data = "application/octet-stream", raw
    request = urllib.request.Request(BASE + path, data=data, method=method, headers=all_headers)
    try:
        with urllib.request.urlopen(request, context=CONTEXT, timeout=timeout) as response:
            return response.status, response.read(), response.headers
    except urllib.error.HTTPError as e:
        return e.code, e.read(), e.headers
    except (urllib.error.URLError, ConnectionError, TimeoutError, socket.timeout) as e:
        return 0, str(e).encode(), {}


def sign_in():
    password = open(os.path.join(SECRETS, "admin_password")).read().strip()
    status, body, headers = call("POST", "/api/v2/session", {"username": ADMIN, "password": password})
    if status != 200:
        sys.exit(f"sign-in failed: HTTP {status} {body[:200]!r}")
    session = json.loads(body)
    cookie = [c for c in headers.get_all("Set-Cookie") if c.startswith("DATAORBIT_SESSION=")][0].split(";")[0]
    state["auth"] = {"Cookie": cookie, "X-CSRF-Token": session["csrfToken"]}
    state["ws"] = f"/api/v2/workspaces/{session['workspaces'][0]['workspaceId']}"
    state["workspace"] = session["workspaces"][0]["workspaceId"]


def ws(path):
    return state["ws"] + path


def health():
    status, body, _ = call("GET", "/actuator/health", timeout=10)
    try:
        return status, json.loads(body).get("status")
    except ValueError:
        return status, None


def wait_until(check, seconds=180, every=2):
    deadline = time.time() + seconds
    while time.time() < deadline:
        value = check()
        if value:
            return value
        time.sleep(every)
    return None


def wait_healthy(seconds=180):
    return wait_until(lambda: health() == (200, "UP"), seconds)


def csv_bytes(size, tag):
    line = f"{tag},2026-12-01,12.50,some text for padding the line\n".encode()
    header = b"region,order_date,amount,note\n"
    return header + line * ((size - len(header)) // len(line))


def create_request(name, asset, content):
    status, body, _ = call("POST", ws("/ingestion-requests"), {"connectorId": "file-upload", "originalFilename": name,
                                                                "targetAssetName": asset,
                                                                "declaredSizeBytes": len(content)})
    if status != 201:
        raise RuntimeError(f"create: HTTP {status} {body[:200]!r}")
    return json.loads(body)["requestId"]


def put_content(request, content):
    return call("PUT", ws(f"/ingestion-requests/{request}/content"), raw=content,
                headers={"X-Content-SHA256": hashlib.sha256(content).hexdigest()}, timeout=300)


def request_view(request):
    status, body, _ = call("GET", ws(f"/ingestion-requests/{request}"))
    return json.loads(body) if status == 200 else None


def ingest(name, asset, content):
    request = create_request(name, asset, content)
    status, body, _ = put_content(request, content)
    if status != 200:
        raise RuntimeError(f"content: HTTP {status} {body[:200]!r}")
    call("POST", ws(f"/ingestion-requests/{request}/submit"))
    return request, wait_until(lambda: (lambda v: v if v and v["disposition"] != "NONE" else None)(request_view(request)))


def asset_id(name):
    _, body, _ = call("GET", ws(f"/assets?q={name}"))
    return next(a["assetId"] for a in json.loads(body)["items"] if a["name"] == name)


def safe(body):
    text = body.decode("utf-8", "replace")
    return not any(s in text for s in ("Exception", "\tat ", STORAGE, "jdbc:", "SELECT "))


def run(drill, function):
    try:
        function()
    except Exception as e:  # a drill that crashes is a failed drill, and the others still run
        result(False, drill, f"{type(e).__name__}: {e}")


# ---- drills ----

def api_started_at():
    container = compose("ps", "-q", "api").strip()
    return subprocess.run(["docker", "inspect", "-f", "{{.State.StartedAt}}", container],
                          capture_output=True, text=True, check=True).stdout.strip()


def database_interruption():
    started = api_started_at()
    compose("stop", "db")
    status, body, _ = call("POST", ws("/ingestion-requests"), {"connectorId": "file-upload",
                                                               "originalFilename": "while-down.csv"}, timeout=60)
    down = health()
    code = json.loads(body).get("code") if body.startswith(b"{") else None
    result(status >= 500 and safe(body), "database interruption: requests while the database is stopped",
           f"create answered {status} {code} with a safe body; health {down[0]} {down[1]}")
    compose("start", "db")
    # The API exits once it notices that it lost the database's ownership lock (ADR-0002) and Compose
    # starts it again; health can still answer UP from the old process just before it exits. So wait
    # for the restarted process before checking recovery.
    restarted = wait_until(lambda: api_started_at() != started, 120)
    recovered = restarted and wait_healthy(240)
    sign_in()
    request, view = ingest("after-db.csv", named("drill-after-db"), csv_bytes(10_000, "north"))
    restarts = compose("ps", "--format", "{{.Name}} {{.Status}}", "api").strip()
    result(bool(recovered) and view and view["disposition"] == "REGISTERED",
           "database interruption: recovery after the database is back",
           f"the API restarted and is UP again, a new ingestion was REGISTERED; api: {restarts}")


def application_restart_during_execution():
    content = csv_bytes(100_000_000, "east")
    request = create_request("restart.csv", named("drill-restart"), content)
    status, _, _ = put_content(request, content)
    assert status == 200, status
    call("POST", ws(f"/ingestion-requests/{request}/submit"))
    time.sleep(0.3)  # the job is claimed and validating a 100 MB file when the process dies
    compose("kill", "-s", "SIGKILL", "api")
    compose("start", "api")
    wait_healthy(240)
    sign_in()
    view = wait_until(lambda: (lambda v: v if v and v["disposition"] != "NONE" else None)(request_view(request)), 240)
    ok = view is not None and view["disposition"] == "REGISTERED"
    if ok:
        asset = asset_id(named("drill-restart"))
        _, _, headers = call("HEAD", ws(f"/assets/{asset}/versions/1/content"))
        _, version, _ = call("GET", ws(f"/assets/{asset}/versions/1"))
        ok = json.loads(version)["sha256"] == hashlib.sha256(content).hexdigest()
    _, job, _ = call("GET", ws(f"/jobs/{view['jobId']}")) if view else (0, b"{}", {})
    attempts = json.loads(job).get("attemptCount") if job else None
    result(ok, "application restart during execution (process killed while a 100 MB ingestion ran)",
           f"after restart the request is {view and view['disposition']}, job attempts {attempts}, "
           "the version's SHA-256 equals the upload's")


def storage_interruption():
    target = f"{STORAGE}/workspaces/{state['workspace']}"
    # Every directory of the workspace becomes read-only, as on a volume that turned read-only.
    compose("exec", "-T", "-u", "0", "api", "find", target, "-type", "d", "-exec", "chmod", "a-w", "{}", "+")
    content = csv_bytes(10_000, "west")
    try:
        request = create_request("storage.csv", named("drill-storage"), content)
        status, body, _ = put_content(request, content)
        view = request_view(request)
        result(status >= 400 and safe(body) and view["uploadState"] != "STAGED",
               "storage interruption: upload while the workspace directory is not writable",
               f"content answered {status} {json.loads(body).get('code')} with a safe body; "
               f"upload state {view['uploadState']}")
    finally:
        compose("exec", "-T", "-u", "0", "api", "find", target, "-type", "d", "-exec", "chmod", "u+w", "{}", "+")
    status, body, _ = put_content(request, content)
    if status != 200:
        request = create_request("storage-2.csv", named("drill-storage"), content)
        status, body, _ = put_content(request, content)
    call("POST", ws(f"/ingestion-requests/{request}/submit"))
    view = wait_until(lambda: (lambda v: v if v and v["disposition"] != "NONE" else None)(request_view(request)))
    result(view is not None and view["disposition"] == "REGISTERED", "storage interruption: recovery",
           f"after the directory is writable again the file is {view and view['disposition']}")


def network_interruption_during_upload():
    content = csv_bytes(20_000_000, "south")
    request = create_request("network.csv", named("drill-network"), content)
    connection = http.client.HTTPSConnection(HOST, PORT, context=CONTEXT, timeout=30)
    connection.putrequest("PUT", ws(f"/ingestion-requests/{request}/content"))
    for name, value in {"Origin": ORIGIN, **state["auth"], "Content-Type": "application/octet-stream",
                        "Content-Length": str(len(content)),
                        "X-Content-SHA256": hashlib.sha256(content).hexdigest()}.items():
        connection.putheader(name, value)
    connection.endheaders()
    connection.send(content[: len(content) // 2])
    connection.sock.shutdown(socket.SHUT_RDWR)
    connection.close()
    view = wait_until(lambda: (lambda v: v if v and v["uploadState"] != "UPLOADING" else None)(request_view(request)), 60)
    state_after = view["uploadState"] if view else "UPLOADING"
    result(state_after != "STAGED", "network interruption: connection cut halfway through an upload",
           f"upload state afterwards {state_after}, nothing staged from half a file")
    status, body, _ = put_content(request, content)
    if status == 200:
        call("POST", ws(f"/ingestion-requests/{request}/submit"))
        final = wait_until(lambda: (lambda v: v if v and v["disposition"] != "NONE" else None)(request_view(request)))
        seen = f"sending the whole file again answered 200 and the request is {final and final['disposition']}"
        ok = final is not None and final["disposition"] == "REGISTERED"
    else:
        retry = create_request("network-2.csv", named("drill-network"), content)
        ok = put_content(retry, content)[0] == 200
        seen = f"the interrupted request refuses a resend ({status}, {json.loads(body).get('code')}); a new request uploads"
    result(ok, "network interruption: recovery", seen)


def duplicate_requests():
    content = csv_bytes(10_000, "dup")
    request, view = ingest("duplicate.csv", named("drill-duplicate"), content)
    submit_again = call("POST", ws(f"/ingestion-requests/{request}/submit"))
    put_again = put_content(request, content)
    _, jobs, _ = call("GET", ws(f"/jobs?size=100"))
    same = [j for j in json.loads(jobs)["items"] if j.get("jobId") == view["jobId"]]
    result(submit_again[0] == 409 and put_again[0] == 409 and len(same) == 1,
           "duplicate requests: a second submit and a second upload of the same request",
           f"submit again {submit_again[0]} {json.loads(submit_again[1]).get('code')}, upload again "
           f"{put_again[0]} {json.loads(put_again[1]).get('code')}; one job")


def corrupted_artifact():
    asset = asset_id(named("drill-duplicate"))
    _, version, _ = call("GET", ws(f"/assets/{asset}/versions/1"))
    key = json.loads(version)["storageReference"]["objectKey"] if "storageReference" in json.loads(version) else None
    if key is None:
        key = compose("exec", "-T", "db", "psql", "-U", "dataorbit", "-d", "dataorbit", "-Atc",
                      f"SELECT storage_object_key FROM catalog_asset_versions WHERE asset_id = '{asset}'").strip()
    path = f"{STORAGE}/{key}"
    original = compose("exec", "-T", "-u", "0", "api", "sh", "-c", f"head -c 1 {path}")
    compose("exec", "-T", "-u", "0", "api", "sh", "-c", f"printf X | dd of={path} bs=1 count=1 conv=notrunc 2>/dev/null")
    try:
        status, body, _ = call("GET", ws(f"/assets/{asset}/versions/1/content"))
        code = json.loads(body).get("code") if status != 200 else None
        result(status == 409 and code == "STORED_OBJECT_CHANGED" and safe(body),
               "corrupted artifact: one byte of a stored version changed on disk",
               f"download answered {status} {code}; no bytes served")
    finally:
        compose("exec", "-T", "-u", "0", "api", "sh", "-c",
                f"printf %s '{original}' | dd of={path} bs=1 count=1 conv=notrunc 2>/dev/null")
    status, _, _ = call("GET", ws(f"/assets/{asset}/versions/1/content"))
    result(status == 200, "corrupted artifact: after the byte is put back", f"download answered {status}")


if not wait_healthy(60):
    sys.exit("the stack is not healthy; start it first")
sign_in()
for name, drill in [("duplicate requests", duplicate_requests), ("corrupted artifact", corrupted_artifact),
                    ("network interruption", network_interruption_during_upload),
                    ("storage interruption", storage_interruption),
                    ("application restart", application_restart_during_execution),
                    ("database interruption", database_interruption)]:
    print(f"==> {name}", flush=True)
    run(name, drill)
print(f"{len(failures)} drill(s) failed" if failures else "all drills passed")
sys.exit(1 if failures else 0)
