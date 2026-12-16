# CSV parser conformance experiment

Research for [#28](https://github.com/rakshitsharma0402/DataOrbit/issues/28) and [ADR-0004](../../docs/adr/0004-csv-parser-selection-deferred-to-milestone-3.md): uniVocity vs FastCSV 4.x against the CSV conformance workbook (handbook chapter 28).

This is a standalone Maven project. It is **not** part of the `backend` reactor or CI, and no production module depends on it. The results are in [RESULTS.md](RESULTS.md).

**Frozen.** This project is the record of the parser decision and is not maintained further. The production validator is `StrictCsvFileValidator` in `backend/formats` (`formats.infrastructure.validation.csv`; [#30](https://github.com/rakshitsharma0402/DataOrbit/issues/30), moved from `backend/validation` in v2 M6). Its conformance suite (`CsvConformanceTest`) carries these fixtures, in `backend/formats/src/test/resources/csv-conformance/`, and adds new ones there.

## Run it

Requires JDK 25 and Maven 3.9 (see `docs/setup.md`).

```bash
cd experiments/csv-parser-conformance
mvn verify                  # conformance: every fixture against every candidate
mvn -Pperformance verify    # capped-heap runs (-Xmx64m), gate-passing candidates only
```

`mvn verify` completes even when a candidate fails fixtures: failures are findings, listed by Surefire and in `target/results/conformance.md`. The performance profile generates about 1.2 GB of input under `target/perf/` (removed by `mvn clean`) and writes `target/results/performance.md`.

## Layout

- `fixtures/`: the workbook fixtures as raw bytes, and `expected.tsv` with each file's SHA-256, the rules it exercises, its limits and the expected outcome, issues, truncation and decoded records. The harness refuses a fixture whose bytes no longer match.
- `src/main/java/.../experiment/csv/`:
  - `Candidate`: the common contract.
  - `FastCsvCandidate` and `UnivocityCandidate`: the two adapters.
  - `StrictUtf8Reader` and `Validation`: the layers both adapters share, so neither gains from them.
- `src/test/java/.../experiment/csv/`:
  - `ConformanceTest`: verdicts, gates and the results table.
  - `Fixtures`: the manifest, plus fixtures generated because they are too large to commit, or need an injected fault.
  - `PerformanceTest`.
