# ADR-0004: CSV parser selection deferred to Milestone 3

- Status: Accepted. Outcome recorded 2026-11-30: **FastCSV 4.4.1 selected** (see [Outcome](#outcome-2026-11-30))
- Date: 2026-11-23 (decision deferred); 2026-11-30 (outcome)
- Handbook references: "CSV validation as a bounded language", "Parser selection is intentionally not settled", "CSV conformance workbook".

## Context

V1 defines a strict CSV dialect: strict UTF-8 with one optional leading BOM, comma-only separator, strict quote boundaries, header equality via NFC, and four independent limits. The record limit counts **original UTF-8 source bytes**, while the field limit counts **decoded UTF-16 units**. Most parsers are lenient by default and operate on decoded characters, so strictness and byte accounting are exactly where a library can silently fail. The approved shortlist is uniVocity and FastCSV 4.x.

## Decision

- No parser is selected and none is added to production modules until Milestone 3.
- Milestone 3 begins with a time-boxed experiment in `experiments/csv-parser-conformance/`, outside the nine production Maven modules, using JUnit 5 and the fixtures in the handbook's CSV conformance workbook, stored as **raw byte arrays**.
- Each fixture records PASS, FAIL, PASS_WITH_ADAPTER or UNVERIFIED per candidate. A candidate must pass strictness and resource-safety gates (no unbounded allocation, limits enforced during tokenization) before any performance comparison. Performance runs use 10 MB, 100 MB and 250 MB files plus pathological cases, recording Java version, heap cap, library versions, fixture checksums, time and peak heap.
- Source-byte accounting is expected to need a counting layer around the input stream, independent of the parser.
- The chosen adapter's tests become the production `FileValidator` conformance suite.
- When the experiment finishes, this ADR is updated with the outcome (or superseded by a new ADR).

## If neither candidate passes the gates

Writing a small purpose-built tokenizer would depart from the approved shortlist. That is an `architecture change`: record it in a new ADR and review it before implementing.

## Consequences

Milestones 1 and 2 are unaffected. Milestone 3 has a research issue first, then implementation issues that depend on its outcome.

## Verification

Conformance suite results table committed with the experiment; all CSV-* test IDs in the verification catalog pass against the selected adapter.

## Outcome (2026-11-30)

The experiment ran as decided above ([#28](https://github.com/rakshitsharma0402/DataOrbit/issues/28)). The full report is [`experiments/csv-parser-conformance/RESULTS.md`](../../experiments/csv-parser-conformance/RESULTS.md).

**Selected: FastCSV 4.4.1** (`de.siegmar:fastcsv`, MIT). It is the only candidate that passed every gate.

| | FastCSV 4.4.1 | uniVocity 2.9.1 |
|---|---|---|
| Dialect / Limits / Diagnostics gates | passed / passed / passed | failed (4) / failed (1) / passed |
| 60 fixtures | 13 PASS · 46 PASS_WITH_ADAPTER · 0 FAIL · 1 UNVERIFIED | 4 PASS · 50 PASS_WITH_ADAPTER · 5 FAIL · 1 UNVERIFIED |
| 64 MiB heap cap, 10–250 MB valid and pathological inputs | all 8 correct; pathological inputs stop at the first violation | not run (failed a gate) |
| Maintenance | release November 2026 | last release January 2021 |

**Why uniVocity was rejected.** These are limits of the library that an adapter cannot work around:
- It accepts one line separator per input, so mixed CR, LF and CRLF files are tokenized wrongly.
- It silently drops whitespace after a closing quote, so `"x" ,y` is accepted.
- It has no record-size cap. A record is bounded only by columns × characters per column.

**What the library enforces.** FastCSV is configured strictly:
- `allowExtraCharsAfterClosingQuote(false)`, `allowUnclosedQuote(false)`, `trimWhitespacesAroundQuotes(false)`
- comments off, empty lines kept, a variable field count allowed

With that configuration the library itself handles quote boundaries, unclosed quotes, CR/LF/CRLF (mixed, inside and outside quotes) and the physical starting line of each record.

**What the adapter enforces.** These are DataOrbit rules, and neither candidate provides them:
- strict UTF-8 decoding with one leading BOM, before the parser, which reads chars, not bytes
- a quote inside an unquoted field (the library accepts it and reports `quoted = false`)
- blank and whitespace-only lines
- the field, record and column limits, checked in a `CsvCallbackHandler` as each field is tokenized; the record limit is a running total of source bytes
- header comparison keys, column consistency, the issue budget, and keeping a storage read failure an `IOException`

**Memory bound.** `maxBufferSize` bounds memory for one field. It must be at least `2 × maxFieldUtf16Units + 3 + 8192`: the field read so far, plus one read chunk of the library. A smaller cap rejects legal fields that cross a chunk boundary.

**Carried into #29 and #30:**
- FastCSV goes into the `validation` module only, in #30, which must also add it to that module's dependency allow-list. Until then, no production module depends on a parser.
- The adapter's exceeded-buffer error is recognised by its message text. #30 pins this with a test, and every FastCSV upgrade must re-run the conformance suite.
- Fixture DIA-A (error priority within the issue budget) cannot be built from the ten issue codes. Error priority is unit-tested directly instead.
- Two edge cases to settle in #30, each with a fixture:
  - the INVALID_ENCODING line when the bad byte lies inside a multi-line quoted field
  - a whitespace-only line longer than the record limit

