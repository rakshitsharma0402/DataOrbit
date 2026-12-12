# Generates the CSV inputs of the V1 baseline measurement (docs/design/v2/08-performance-budgets.md).
# Usage: mkdir -p /tmp/m0bench/data && python3 generate_csv.py 1000000 10000000 100000000 250000000
import sys
def gen(path, size, valid=True):
    header = b"order_id,region,amount,order_date,note\n"
    with open(path, "wb") as f:
        f.write(header); n = len(header); i = 0
        while True:
            row = b"%d,region-%d,%d.%02d,2026-%02d-%02d,plain text value\n" % (i, i % 17, i % 10000, i % 100, i % 12 + 1, i % 28 + 1)
            if n + len(row) > size - 64: break
            f.write(row); n += len(row); i += 1
        rest = size - n
        if rest > 0:
            # pad with a last row of the right length: id plus filler in the note field
            pre = b"%d,r,1,2026-01-01," % i
            f.write(pre + b"x" * max(0, rest - len(pre) - 1) + b"\n"); n += rest
        if not valid:
            f.seek(len(header)); f.write(b"\"unterminated")
for s in sys.argv[1:]:
    gen(f"/tmp/m0bench/data/valid-{s}.csv", int(s))
gen("/tmp/m0bench/data/invalid-10000000.csv", 10000000, valid=False)
gen("/tmp/m0bench/data/valid-1000.csv", 1000)
