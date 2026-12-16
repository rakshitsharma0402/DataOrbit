# Measures a running v2 backend the way v1_bench.py measures V1 (specification 08, section 5): the same
# files and workloads through /api/v2, so both versions can be compared on one machine.
# Usage: python3 v2_bench.py <admin-password-file> sizes | small 500 | latency | concurrent 4
# The backend listens on 127.0.0.1:8080 with the allowed origin http://127.0.0.1:5173 and jobs enabled.
# An ingestion is timed from submit until its request has a disposition (the job finished), which is
# what V1's synchronous Execute measured.
import concurrent.futures as cf
import hashlib
import http.client
import json
import os
import statistics
import sys
import time
import uuid

H, P = "127.0.0.1", 8080
ORIGIN = "http://127.0.0.1:5173"
DATA = os.environ.get("BENCH_DATA", "/tmp/m0bench/data")
AUTH = {}


def req(method, path, body=None, headers=None, stream_file=None, raw=False):
    c = http.client.HTTPConnection(H, P, timeout=600)
    h = {"Origin": ORIGIN, **AUTH, **(headers or {})}
    if stream_file:
        h["Content-Length"] = str(os.path.getsize(stream_file))
        h["Content-Type"] = "application/octet-stream"
        c.putrequest(method, path)
        for k, v in h.items():
            c.putheader(k, v)
        c.endheaders()
        with open(stream_file, "rb") as f:
            while True:
                b = f.read(1 << 20)
                if not b:
                    break
                c.send(b)
    else:
        data = json.dumps(body).encode() if body is not None else None
        if data is not None:
            h["Content-Type"] = "application/json"
        c.request(method, path, body=data, headers=h)
    r = c.getresponse()
    if raw:
        sha, n = hashlib.sha256(), 0
        while True:
            b = r.read(1 << 20)
            if not b:
                break
            sha.update(b)
            n += len(b)
        c.close()
        return r.status, {"bytes": n, "sha256": sha.hexdigest()}, r.headers
    d = r.read()
    c.close()
    return r.status, (json.loads(d) if d else None), r.headers


def sign_in(password_file):
    password = open(password_file).read().strip()
    s, d, headers = req("POST", "/api/v2/session", {"username": "admin", "password": password})
    assert s == 200, (s, d)
    cookie = [v for k, v in headers.items() if k.lower() == "set-cookie" and v.startswith("DATAORBIT_SESSION=")][0]
    AUTH.update({"Cookie": cookie.split(";")[0], "X-CSRF-Token": d["csrfToken"]})
    return f"/api/v2/workspaces/{d['workspaces'][0]['workspaceId']}"


def ingest(ws, path):
    size = os.path.getsize(path)
    t0 = time.perf_counter()
    s, d, _ = req("POST", f"{ws}/ingestion-requests", {"connectorId": "file-upload", "formatId": "csv",
                                                       "originalFilename": os.path.basename(path),
                                                       "targetAssetName": f"bench-{uuid.uuid4()}",
                                                       "declaredSizeBytes": size})
    assert s == 201, (s, d)
    request = d["requestId"]
    t1 = time.perf_counter()
    s, d, _ = req("PUT", f"{ws}/ingestion-requests/{request}/content", stream_file=path)
    assert s == 200, (s, d)
    t2 = time.perf_counter()
    s, d, _ = req("POST", f"{ws}/ingestion-requests/{request}/submit")
    assert s == 202, (s, d)
    while True:
        s, view, _ = req("GET", f"{ws}/ingestion-requests/{request}")
        if view["disposition"] != "NONE":
            break
        time.sleep(0.005)
    t3 = time.perf_counter()
    return view, {"init": t1 - t0, "upload": t2 - t1, "execute": t3 - t2}


def download(ws, view):
    t0 = time.perf_counter()
    s, d, _ = req("GET", f"{ws}/assets/{view['assetId']}/versions/1/content", raw=True)
    assert s == 200, s
    return time.perf_counter() - t0, d


def pct(xs, p):
    xs = sorted(xs)
    k = (len(xs) - 1) * p / 100
    f = int(k)
    c = min(f + 1, len(xs) - 1)
    return xs[f] + (xs[c] - xs[f]) * (k - f)


def lat(path, n=500):
    ts = []
    for _ in range(n):
        t0 = time.perf_counter()
        s, _, _ = req("GET", path)
        ts.append((time.perf_counter() - t0) * 1000)
        assert s == 200, (s, path)
    return {"n": n, "p50_ms": round(pct(ts, 50), 2), "p95_ms": round(pct(ts, 95), 2), "p99_ms": round(pct(ts, 99), 2),
            "max_ms": round(max(ts), 2)}


ws = sign_in(sys.argv[1])
mode = sys.argv[2]
out = {}
if mode == "sizes":
    for name in ["valid-1000000.csv", "valid-10000000.csv", "valid-100000000.csv", "valid-250000000.csv",
                 "invalid-10000000.csv"]:
        p = f"{DATA}/{name}"
        runs = []
        for _ in range(3):
            view, t = ingest(ws, p)
            dt, dl = download(ws, view) if view["disposition"] == "REGISTERED" else (None, None)
            if dl:
                assert dl["bytes"] == os.path.getsize(p)
            runs.append({"upload_s": round(t["upload"], 3), "ingest_s": round(t["execute"], 3),
                         "download_s": dt and round(dt, 3), "disposition": view["disposition"]})
        out[name] = runs
elif mode == "small":
    n = int(sys.argv[3])
    ts = []
    t0 = time.perf_counter()
    for _ in range(n):
        view, t = ingest(ws, f"{DATA}/valid-1000.csv")
        ts.append(t["init"] + t["upload"] + t["execute"])
    total = time.perf_counter() - t0
    out = {"count": n, "total_s": round(total, 2), "per_ingest_ms_p50": round(pct([x * 1000 for x in ts], 50), 2),
           "p95": round(pct([x * 1000 for x in ts], 95), 2), "ingests_per_s": round(n / total, 1)}
elif mode == "latency":
    s, page, _ = req("GET", f"{ws}/assets?size=50")
    asset = page["items"][0]["assetId"]
    s, requests, _ = req("GET", f"{ws}/ingestion-requests?size=1")
    request = requests["items"][0]
    out = {"version": lat("/api/v2/version"), "asset_list_page_50": lat(f"{ws}/assets?size=50"),
           "asset": lat(f"{ws}/assets/{asset}"), "asset_version": lat(f"{ws}/assets/{asset}/versions/1"),
           "ingestion_request": lat(f"{ws}/ingestion-requests/{request['requestId']}"),
           "job": lat(f"{ws}/jobs/{request['jobId']}"),
           "ingestion_list_page_50": lat(f"{ws}/ingestion-requests?size=50"),
           "assets_in_workspace": page.get("totalItems", page.get("total"))}
elif mode == "concurrent":
    k = int(sys.argv[3])
    p = f"{DATA}/valid-10000000.csv"
    t0 = time.perf_counter()
    with cf.ThreadPoolExecutor(k) as ex:
        res = list(ex.map(lambda _: ingest(ws, p)[1], range(k)))
    wall = time.perf_counter() - t0
    out = {"parallel": k, "wall_s": round(wall, 2), "max_upload_s": round(max(r["upload"] for r in res), 2),
           "max_ingest_s": round(max(r["execute"] for r in res), 2), "aggregate_MBps": round(k * 10 / wall, 1)}
    s, requests, _ = req("GET", f"{ws}/ingestion-requests?size=1")
    request = requests["items"][0]["requestId"]
    with cf.ThreadPoolExecutor(16) as ex:
        rs = list(ex.map(lambda _: lat(f"{ws}/ingestion-requests/{request}", 100), range(16)))
    out["status_16_clients"] = {"p50_ms_median": round(statistics.median(r["p50_ms"] for r in rs), 2),
                                "p95_ms_max": round(max(r["p95_ms"] for r in rs), 2)}
print(json.dumps(out, indent=1))
