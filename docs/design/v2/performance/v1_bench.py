# Measures a running V1 backend on 127.0.0.1:8080 (docs/design/v2/08-performance-budgets.md).
# Usage: python3 v1_bench.py sizes | small 500 | latency | concurrent 4
import http.client, json, time, hashlib, os, sys, statistics, threading, concurrent.futures as cf
H, P = "127.0.0.1", 8080
ORIGIN = {"Origin": "http://127.0.0.1:5173"}
def req(method, path, body=None, headers=None, stream_file=None):
    c = http.client.HTTPConnection(H, P, timeout=600)
    h = dict(ORIGIN); h.update(headers or {})
    if stream_file:
        size = os.path.getsize(stream_file); h["Content-Length"] = str(size)
        c.putrequest(method, path)
        for k, v in h.items(): c.putheader(k, v)
        c.endheaders()
        with open(stream_file, "rb") as f:
            while True:
                b = f.read(1 << 20)
                if not b: break
                c.send(b)
    else:
        data = json.dumps(body).encode() if body is not None else None
        if data is not None: h["Content-Type"] = "application/json"
        c.request(method, path, body=data, headers=h)
    r = c.getresponse()
    if path.endswith("/download"):
        sha = hashlib.sha256(); n = 0
        while True:
            b = r.read(1 << 20)
            if not b: break
            sha.update(b); n += len(b)
        c.close(); return r.status, {"bytes": n, "sha256": sha.hexdigest()}
    d = r.read(); c.close()
    return r.status, (json.loads(d) if d else None)
def ingest(path):
    size = os.path.getsize(path)
    t0 = time.perf_counter()
    s, d = req("POST", "/api/v1/uploads/initialize", {"originalFilename": os.path.basename(path), "declaredSizeBytes": size}); assert s == 201, (s, d)
    ds = d["datasetId"]; t1 = time.perf_counter()
    s, d = req("PUT", f"/api/v1/uploads/{ds}/content", headers={"Content-Type": "text/csv"}, stream_file=path); assert s == 200, (s, d)
    t2 = time.perf_counter()
    s, d = req("POST", f"/api/v1/datasets/{ds}/execute"); assert s == 200, (s, d)
    t3 = time.perf_counter()
    s2, st = req("GET", f"/api/v1/datasets/{ds}")
    return ds, {"init": t1 - t0, "upload": t2 - t1, "execute": t3 - t2, "job": d}, st
def download(ds):
    t0 = time.perf_counter(); s, d = req("GET", f"/api/v1/datasets/{ds}/download"); assert s == 200, s
    return time.perf_counter() - t0, d
def pct(xs, p):
    xs = sorted(xs); k = (len(xs) - 1) * p / 100; f = int(k); c = min(f + 1, len(xs) - 1)
    return xs[f] + (xs[c] - xs[f]) * (k - f)
def lat(path, n=500):
    ts = []
    for _ in range(n):
        t0 = time.perf_counter(); s, _ = req("GET", path); ts.append((time.perf_counter() - t0) * 1000); assert s == 200, (s, path)
    return {"n": n, "p50_ms": round(pct(ts, 50), 2), "p95_ms": round(pct(ts, 95), 2), "p99_ms": round(pct(ts, 99), 2), "max_ms": round(max(ts), 2)}
out = {}
mode = sys.argv[1]
if mode == "sizes":
    for name in ["valid-1000000.csv", "valid-10000000.csv", "valid-100000000.csv", "valid-250000000.csv", "invalid-10000000.csv"]:
        p = f"/tmp/m0bench/data/{name}"; runs = []
        for i in range(3):
            ds, t, st = ingest(p)
            dt, dl = download(ds) if st.get("disposition") == "STORED" else (None, None)
            if dl: assert dl["bytes"] == os.path.getsize(p)
            runs.append({"upload_s": round(t["upload"], 3), "execute_s": round(t["execute"], 3), "download_s": dt and round(dt, 3),
                         "disposition": st.get("disposition"), "tier": st.get("storageTier")})
        out[name] = runs
elif mode == "small":
    n = int(sys.argv[2]); ts = []; t0 = time.perf_counter()
    for i in range(n):
        ds, t, st = ingest("/tmp/m0bench/data/valid-1000.csv"); ts.append(t["init"] + t["upload"] + t["execute"])
    total = time.perf_counter() - t0
    out = {"count": n, "total_s": round(total, 2), "per_ingest_ms_p50": round(pct([x*1000 for x in ts], 50), 2), "p95": round(pct([x*1000 for x in ts], 95), 2), "ingests_per_s": round(n / total, 1), "last": ds}
elif mode == "latency":
    s, page = req("GET", "/api/v1/datasets?page=0&size=50"); ds = page["items"][0]["datasetId"] if "items" in page else page["content"][0]["datasetId"]
    out = {"version": lat("/api/v1/version"), "list_page_50": lat("/api/v1/datasets?page=0&size=50"),
           "dataset": lat(f"/api/v1/datasets/{ds}"), "status": lat(f"/api/v1/datasets/{ds}/status"),
           "jobs": lat(f"/api/v1/datasets/{ds}/jobs"), "events": lat(f"/api/v1/datasets/{ds}/events?page=0&size=50"),
           "page_meta": {k: v for k, v in page.items() if k != "items"}}
elif mode == "concurrent":
    k = int(sys.argv[2]); p = "/tmp/m0bench/data/valid-10000000.csv"
    t0 = time.perf_counter()
    with cf.ThreadPoolExecutor(k) as ex: res = list(ex.map(lambda _: ingest(p)[1], range(k)))
    wall = time.perf_counter() - t0
    out = {"parallel": k, "wall_s": round(wall, 2), "max_upload_s": round(max(r["upload"] for r in res), 2), "max_execute_s": round(max(r["execute"] for r in res), 2), "aggregate_MBps": round(k * 10 / wall, 1)}
    # parallel status reads
    s, page = req("GET", "/api/v1/datasets?page=0&size=1"); 
    items = page.get("items") or page.get("content"); ds = items[0]["datasetId"]
    def burst(_):
        return lat(f"/api/v1/datasets/{ds}/status", 100)
    with cf.ThreadPoolExecutor(16) as ex: rs = list(ex.map(burst, range(16)))
    out["status_16_clients"] = {"p50_ms_median": round(statistics.median(r["p50_ms"] for r in rs), 2), "p95_ms_max": round(max(r["p95_ms"] for r in rs), 2)}
print(json.dumps(out, indent=1))
