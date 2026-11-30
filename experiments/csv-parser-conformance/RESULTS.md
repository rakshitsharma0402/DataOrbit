# Results: CSV parser conformance experiment

Issue [#28](https://github.com/rakshitsharma0402/DataOrbit/issues/28) · [ADR-0004](../../docs/adr/0004-csv-parser-selection-deferred-to-milestone-3.md) · run on 30 November 2026.

## Summary

| | FastCSV 4.4.1 | uniVocity 2.9.1 |
|---|---|---|
| Dialect gate | **passed** | failed (4 fixtures) |
| Limits gate | **passed** | failed (1 fixture) |
| Diagnostics gate | **passed** | passed |
| Verdicts (60 fixtures) | 13 PASS · 46 PASS_WITH_ADAPTER · 0 FAIL · 1 UNVERIFIED | 4 PASS · 50 PASS_WITH_ADAPTER · 5 FAIL · 1 UNVERIFIED |
| Capped-heap runs (64 MiB) | all 8 inputs correct, including 250 MB pathological inputs | not run: failed a gate (ADR-0004) |
| Licence | MIT | Apache 2 |
| Latest release · last commit | 4.4.1, 8 Nov 2026 · Nov 2026 | 2.9.1, Jan 2021 · Apr 2021 (104 open issues) |

**Only FastCSV 4.4.1 passes every strictness and resource-safety gate.** The decision is recorded in ADR-0004 after review, not here.

Neither library implements DataOrbit's dialect alone: most fixtures pass only **with adapter code**. That's expected. Header comparison keys, column consistency, the issue budget and source-byte accounting are DataOrbit rules, not CSV parsing. What separates the candidates is whether the adapter *can* enforce the rules around the library. With uniVocity it can't, because the library discards or hides the information needed.

## Method

- **Fixtures.** 52 workbook fixtures are committed as raw bytes with SHA-256 (`fixtures/expected.tsv`). Six more are generated at the default limits (LIM-A–D, plus LIM-C2/D2 with two-byte characters). DIA-D injects a storage read failure. DIA-A can't be constructed (see Open items).
- **Same footing.** Both candidates share `StrictUtf8Reader` (strict UTF-8, one leading BOM) and `Validation` (header keys, column count, issue budget), so neither gains from them. Each candidate declares, per rule, whether the library or its adapter enforces it.
- **Verdicts.**
  - **PASS:** the outcome, issues and line numbers, truncation, and (where listed) the decoded records with their starting lines are exactly as expected, and the library enforces every rule the fixture exercises.
  - **PASS_WITH_ADAPTER:** the same, but adapter code enforces at least one of those rules.
  - **FAIL:** anything else.
  - **UNVERIFIED:** not tested, with a stated reason.
- **Gates before speed.** A candidate with any FAIL isn't measured. The performance runs use a JVM capped at 64 MiB of heap, so a 250 MB input that completes or stops correctly can't have been held in memory.
- **Reproduce.** `mvn verify` and `mvn -Pperformance verify` in this directory.

## Who enforces what

| Rule | FastCSV | uniVocity |
|---|---|---|
| Strict UTF-8 and leading BOM | adapter (shared reader) | adapter (shared reader) |
| Line separators (LF, CRLF, CR, **mixed**) | **library** | library, **one separator per input only** |
| Physical line numbers of record starts | **library** | adapter (the library reports where parsing ended) |
| Blank and whitespace-only lines | adapter | adapter |
| Quoted commas, doubled quotes, quoted newlines | **library** | adapter (from raw text kept with `keepQuotes`) |
| Nothing after a closing quote; unclosed quote | **library** | adapter, **but whitespace after a closing quote is silently dropped** |
| Quote inside an unquoted field | adapter (the library reports `quoted=false`) | adapter |
| Field limit (UTF-16 units) | adapter, per field as tokenized; the library's `maxBufferSize` bounds memory | adapter, after the whole record; `maxCharsPerColumn` bounds one field |
| Record limit (source bytes) | adapter, running total as each field arrives | adapter, **only after the library has buffered the whole record** |
| Column limit | adapter, as each field arrives | library (`maxColumns`) |
| Header keys, column consistency, issue budget | adapter (shared) | adapter (shared) |
| Storage read failure stays an `IOException` | adapter (unwraps `UncheckedIOException`) | adapter (unwraps the cause chain) |

## Findings

### uniVocity 2.9.1
1. **Mixed line endings can't be handled (LIN-D, LIN-G, HDR-B, LIM-F fail).**
   - The library accepts one line separator per input, configured or detected from the first line. I tried LF, CRLF and detection (in the probe and the adapter).
   - Whichever is chosen, the other endings stay inside field values.
   - That breaks mixed-ending files, whitespace-only lines (`"  \r"` becomes a header cell), and source-byte counts.
   - Normalizing endings before the parser would require tracking quote state at the byte level, which is a tokenizer in itself.
2. **Whitespace after a closing quote is silently accepted (QUO-F fails).** `"x" ,y` comes back as `"x"` and `y`. The space is gone before the adapter sees the field, so no adapter can reject it.
3. **No record-size cap.**
   - `maxCharsPerColumn` bounds one field and `maxColumns` the field count, so one record may hold up to their product: about 2 × 10⁹ chars at the defaults.
   - Record bytes can only be counted after the whole record is buffered.
   - Not measured, because the candidate failed a gate. It follows from the API.
4. **Limit errors aren't typed.** Exceeding `maxColumns` surfaces only as an internal `ArrayIndexOutOfBoundsException` inside a `TextParsingException`.
5. **Unmaintained.** No release since January 2021, no commit since April 2021, 104 open issues.

### FastCSV 4.4.1
1. **Strict quoting and line handling are in the library.**
   - `allowExtraCharsAfterClosingQuote(false)`, `allowUnclosedQuote(false)` and `trimWhitespacesAroundQuotes(false)`.
   - CR, LF and CRLF, mixed, both inside and outside quotes.
   - The physical starting line of every record.
2. **The callback handler sees every field as it is tokenized.**
   - `CsvCallbackHandler.addField(char[], offset, length, quoted)` delivers each field's characters and whether it was quoted, before any `String` is built.
   - So the field limit, a running record byte total (decoded UTF-8 length + 2 quotes + 1 per doubled quote + separators) and the column limit are all enforced during tokenization.
   - The `huge-record-250MB` input stopped at its fifth field.
3. **`maxBufferSize` bounds one field, with a catch.**
   - The buffer must hold the part of a field read so far **plus one 8,192-char read chunk**.
   - A cap of 2n + 2 rejected legal fields that crossed a chunk boundary (found by LIM-Q and fixed). The correct cap is 2n + 3 + 8192.
   - Exceeding it surfaces as a `CsvParseException` that the adapter recognises by its message text. That's fragile: #30 should pin it with a test and recheck on every FastCSV upgrade.
4. **Lenient by default.**
   - `ofCsvRecord(InputStream, Charset)` decodes with replacement characters.
   - A quote inside an unquoted field is accepted as data.
   - Strict UTF-8 and that quote check must stay in the adapter.
5. **Performance under 64 MiB.**
   - Valid input at roughly 180–280 MB/s across repeated runs on the same machine (Apple Silicon, 8 cores). The timings vary run to run and aren't asserted.
   - Every pathological input stopped with the correct issue at the correct line.

## Open items for #29 and #30

- **DIA-A can't be constructed.** With the ten codes, NO_DATA_RECORDS is the only warning, and it rules out any later data-record error. Error priority is implemented in `Validation` and should be unit-tested directly.
- **The INVALID_ENCODING line** is the physical line of the bad byte. That matches the handbook's "line where the record begins" except when the bad byte sits inside a multi-line quoted field. #30 should decide whether that case needs the record's start line.
- **A whitespace-only line longer than the record limit** would, from reading both adapters, be reported as RECORD_TOO_LARGE, although ignorable lines aren't supposed to consume the record budget. No fixture covers it. It's a rare edge case to settle in #30.
- **#30 needs its own adapter.** It should carry over the shared reader, the buffer-cap formula and these fixtures as the production conformance suite (ADR-0004).

## Appendix A: conformance (generated by `mvn verify`)

Generated by `mvn verify` in `experiments/csv-parser-conformance`. Java 25.0.5.0.2.

### Gates

| Candidate | Dialect | Limits | Diagnostics | PASS | PASS_WITH_ADAPTER | FAIL | UNVERIFIED |
|---|---|---|---|---|---|---|---|
| FastCSV 4.4.1 | passed | passed | passed | 13 | 46 | 0 | 1 |
| uniVocity 2.9.1 | **failed (4)** | **failed (1)** | passed | 4 | 50 | 5 | 1 |

### Per fixture

| Fixture | Description | Bytes | Expected | FastCSV | uniVocity |
|---|---|---|---|---|---|
| ENC-A | ASCII header and one data record | 14 | VALID [] | PASS | PASS |
| ENC-B | One leading BOM before the header | 17 | VALID [] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| ENC-C | BOM bytes in the middle are data, never stripped | 17 | VALID [] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| ENC-D | Invalid UTF-8 continuation byte | 15 | INVALID [INVALID_ENCODING@2] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| ENC-E | Truncated 3-byte UTF-8 sequence mid-file | 22 | INVALID [INVALID_ENCODING@3] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| ENC-E2 | Truncated 3-byte UTF-8 sequence at end of file | 19 | INVALID [INVALID_ENCODING@3] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| ENC-F1 | Supplementary character counts two UTF-16 units: 3 units within a 3-unit limit | 13 | VALID [] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| ENC-F2 | Two supplementary characters are 4 UTF-16 units, over a 3-unit limit | 16 | INVALID [FIELD_TOO_LARGE@2] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| LIN-A | LF only | 12 | VALID [] | PASS | PASS_WITH_ADAPTER |
| LIN-B | CRLF only | 15 | VALID [] | PASS | PASS_WITH_ADAPTER |
| LIN-C | CR only | 12 | VALID [] | PASS | PASS_WITH_ADAPTER |
| LIN-D | Mixed CRLF, CR and LF | 18 | VALID [] | PASS | **FAIL**: got INVALID [INCONSISTENT_COLUMNS@2] |
| LIN-E | No final line separator | 7 | VALID [] | PASS | PASS |
| LIN-F | Quoted newline and blank physical lines; record starts at line 3, next at 6 | 20 | VALID [] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| LIN-G | Mixed separators with a quoted CRLF kept as data (CSV-LIN-06) | 20 | VALID [] | PASS | **FAIL**: got INVALID [MALFORMED_CSV@3] |
| HDR-A | Empty file | 0 | INVALID [EMPTY_FILE@?] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| HDR-B | Only spaces, tabs and blank physical lines | 9 | INVALID [EMPTY_FILE@?] | PASS_WITH_ADAPTER | **FAIL**: got INVALID [EMPTY_HEADER@3] |
| HDR-C | Header only (CSV-HDR-04) | 8 | VALID [NO_DATA_RECORDS@?] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| HDR-D | Empty header cell | 15 | INVALID [EMPTY_HEADER@1] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| HDR-D2 | Header cell empty after strip() | 17 | INVALID [EMPTY_HEADER@1] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| HDR-E | Case-insensitive duplicate | 14 | INVALID [DUPLICATE_HEADER@1] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| HDR-F | Composed and decomposed forms are NFC-equivalent (CSV-HDR-03) | 17 | INVALID [DUPLICATE_HEADER@1] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| HDR-F2 | Duplicate after strip() and lower-case | 12 | INVALID [DUPLICATE_HEADER@1] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| HDR-G | Different accents are not a duplicate | 15 | VALID [] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| HDR-G2 | No full case folding: ß and SS stay distinct | 20 | VALID [] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| QUO-A | Quoted comma is data | 12 | VALID [] | PASS | PASS_WITH_ADAPTER |
| QUO-B | Doubled quote is one literal quote | 13 | VALID [] | PASS | PASS_WITH_ADAPTER |
| QUO-C | Unclosed quote, reported at the record's first line | 17 | INVALID [MALFORMED_CSV@3] | PASS | PASS_WITH_ADAPTER |
| QUO-D | Stray quote in an unquoted field | 10 | INVALID [MALFORMED_CSV@2] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| QUO-E | Space before an opening quote | 11 | INVALID [MALFORMED_CSV@2] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| QUO-F | Space after a closing quote | 11 | INVALID [MALFORMED_CSV@2] | PASS | **FAIL**: got VALID [] |
| QUO-F2 | Text after a closing quote | 11 | INVALID [MALFORMED_CSV@2] | PASS | PASS_WITH_ADAPTER |
| QUO-G | Backslash is not a quote escape | 12 | INVALID [MALFORMED_CSV@2] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| QUO-H | Single quotes are ordinary characters | 13 | VALID [] | PASS | PASS_WITH_ADAPTER |
| COL-A | Trailing empty fields count (CSV-COL-09) | 10 | VALID [] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| COL-B | Too few fields | 9 | INVALID [INCONSISTENT_COLUMNS@2] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| LIM-E | Quoted CRLF counts both bytes: exactly 20 source bytes | 23 | VALID [] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| LIM-E2 | Quoted CRLF: 21 source bytes over a 20-byte limit | 24 | INVALID [RECORD_TOO_LARGE@2] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| LIM-F | External CRLF terminator is not counted | 24 | VALID [] | PASS_WITH_ADAPTER | **FAIL**: got INVALID [RECORD_TOO_LARGE@2] |
| LIM-F2 | Leading BOM is not counted in the first record (CSV-BOM-02) | 26 | VALID [] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| LIM-Q | 8 decoded quote characters are 18 source bytes | 21 | VALID [] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| LIM-Q2 | Doubled quotes count both source bytes | 21 | INVALID [RECORD_TOO_LARGE@2] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| LIM-Q3 | Field limit counts decoded units, not source bytes | 21 | INVALID [FIELD_TOO_LARGE@2] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| LIM-G | Ignored blank lines are not records | 9 | VALID [NO_DATA_RECORDS@?] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| LIM-H | Exactly 1,000 fields including trailing empties | 5894 | VALID [] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| LIM-I | 1,001 fields: TOO_MANY_COLUMNS, not INCONSISTENT_COLUMNS | 5895 | INVALID [TOO_MANY_COLUMNS@2] | PASS_WITH_ADAPTER | PASS |
| LIM-I2 | 1,001 header fields | 4899 | INVALID [TOO_MANY_COLUMNS@1] | PASS_WITH_ADAPTER | PASS |
| LIM-J | Wrong width within the maximum | 5893 | INVALID [INCONSISTENT_COLUMNS@2] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| DIA-B | Budget full and more findings exist: truncated | 14 | INVALID [INCONSISTENT_COLUMNS@2, INCONSISTENT_COLUMNS@3, INCONSISTENT_COLUMNS@4] truncated | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| DIA-B2 | Budget exactly full, nothing more: not truncated | 14 | INVALID [INCONSISTENT_COLUMNS@2, INCONSISTENT_COLUMNS@3, INCONSISTENT_COLUMNS@4] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| DIA-C | Fatal error stops without invented downstream issues | 12 | INVALID [INVALID_ENCODING@2] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| DIA-C2 | Ordinary issue, then a fatal one; nothing after it | 11 | INVALID [INCONSISTENT_COLUMNS@2, MALFORMED_CSV@3] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| LIM-A | Exactly 1,000,000 UTF-16 units in one field | 1000003 | VALID [] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| LIM-B | 1,000,001 UTF-16 units in one field (CSV-LIM-07) | 1000004 | INVALID [FIELD_TOO_LARGE@2] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| LIM-C | Exactly 4,194,304 source bytes in one record | 4194315 | VALID [] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| LIM-D | 4,194,305 source bytes in one record (CSV-LIM-08) | 4194316 | INVALID [RECORD_TOO_LARGE@2] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| LIM-C2 | 4,194,304 source bytes but only 2,194,304 UTF-16 units: bytes, not chars | 4194311 | VALID [] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| LIM-D2 | One more source byte with two-byte characters | 4194312 | INVALID [RECORD_TOO_LARGE@2] | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| DIA-D | Storage read fails part-way: operational exception, not an INVALID report | 160000 | IOException | PASS_WITH_ADAPTER | PASS_WITH_ADAPTER |
| DIA-A | 100 warning candidates followed by a real error | 0 | - | **UNVERIFIED**: Cannot be constructed: NO_DATA_RECORDS is the only warning code and it excludes any later data-record error, so no file has warnings before an error. Error p... | **UNVERIFIED**: Cannot be constructed: NO_DATA_RECORDS is the only warning code and it excludes any later data-record error, so no file has warnings before an error. Error p... |

### Fixture checksums (SHA-256)

- `ENC-A` b57e1a894aa62a12ddad0a68f4caa364a9f5b111631f10e146e28df2f88a7068
- `ENC-B` 650887c1e63bbbf0ca2b29f3195237f7f5f0205442f79ddfedc5cd0293ae5bc1
- `ENC-C` 98002ee1573ad26b5cfbda93da32c3f0cc76ee18b52e29422d2b46224f617542
- `ENC-D` c1f6a984f064274f8cf8fab13c3172649181a93790c4e1798a6f4bfd7d05b571
- `ENC-E` 452da824f5c420208d258bd0410778595a90f661e657bdcc059e00228712a24c
- `ENC-E2` ca7b72c219627db642f24ad43018418b70cb7d7d3ca375b0945ac9725263d25d
- `ENC-F1` dbf3d720be9bf17bc3bb96dd4afd4c3f02430666a456a7b19ed0b3596e73cd7c
- `ENC-F2` 7de0f37f1e04c232229aad49531d649fd1135a94fd480cd35b572d53366638c7
- `LIN-A` b9485148546419a0f6a85e8d708c923557c15d7f3c7d078ef1fa7f7c0f57d5a5
- `LIN-B` 1de5c212a5516d8fde664d51121e79bcddf304759cba930a72188041c85f5b5c
- `LIN-C` 82a923de6dedd9071823fd5c3533413df745313a2b3251de1b725b5d1f65d305
- `LIN-D` 9b3f7d52e7935d535e60236840086c066518afc25b9009002f77b19f561898e8
- `LIN-E` aeedab1ee7a1043753c9ab768594bc8420d7b85491d0be9421edc3813c237f4c
- `LIN-F` 0c56f0fafbdce67b7dea52d82597154cbfffb450d03641b79e6a6f1b6df6bedb
- `LIN-G` 52b4bc4593965a2d286a14389d895fa0aa12904c87c9bdeec8eb4960969b0dd5
- `HDR-A` e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855
- `HDR-B` 12f99d9308b0f71da1c3695858894375c33ddc68c496ac2a0b6171b9a006e944
- `HDR-C` 40d6bfdc74eae2ed68a97137ce414fa4ca6de1b3831cfd9a73c4622d8a8942c1
- `HDR-D` 4a4010624782f461f710d48990cb8d236a36d2f0da2b6c4c7234752d307b244a
- `HDR-D2` 04a5a6f65844ab4c1235ba8dc8f38dc862b22288c300b3a64de7c4995da90976
- `HDR-E` a012d91c22f5721ee449cab9c4f226f4f473537d3751e44b59307b67550d02ec
- `HDR-F` 84c9777c62ddc3f9080565722a329bda5cf9184f39be902528d3190cc41eecc3
- `HDR-F2` 522941c0b6e9eb4d57af6ce92c9aa78fbf71e4ee3c4e6c212785c463f8b002e6
- `HDR-G` b68d09565f4b3ebe2bd543b568b93915eba2361b9f94ffc703729533ed580e0a
- `HDR-G2` 7a732397e9254d4ea214eaa25ad80b0c7b51ab4dafb040b9ff4223f7eaa54cf2
- `QUO-A` 4258e22575c0bf6b7c5a9c4bd757340c386491c602553f7dabb9270665675d10
- `QUO-B` fe02d05f5c5fc00c0eaa7339a366f0ee1f02cf314667b6bc2119880eb1311e93
- `QUO-C` 4153bae2e206d2ce2e92a9aa4bc7961ecc35b935c8d90ebe13a826e722504126
- `QUO-D` d467833190073ad6e7d822004ef0eca06f2e85dbaab95d07b21286d0c00258aa
- `QUO-E` c62b645a6c07bc88015749f62e70167bd8df75972829d7b3f10234bead928b93
- `QUO-F` 5a6b8bc281c954b35b46e9f67f085359a7e146a83cc386477151d92eb6a96bf9
- `QUO-F2` 45000c919e480301a615ced3cb8f2cdf491da32ca18aab9783af00b9c60584b9
- `QUO-G` e79033cc77bbfee1b0869b3e71f6b9caa94a40b138c2041bce157aa03e3b5f54
- `QUO-H` 58e03b2f7f4da9831c02cbaa9b0df29963dcf4fc4d49865146e808cb4d1395aa
- `COL-A` 893a77d69aa1b5e6327860363e0cd85e44905e10fcfb85862f9207ce5d297538
- `COL-B` ad565476f62fe5f6bfc4b17331ff46bf82e96eb45a10272a39d3d7b7ee9addf7
- `LIM-E` 1c9a802f98dbc49556b1a02e3c6337c3f5334c8199959e79dc85cfed3de56af9
- `LIM-E2` e3a3413a6fb7f80b1e96f61e8a26e87a0e10a10953080f5ee7e0d0e219611f42
- `LIM-F` 7ddf4dccbf9f4b84ab33cc404ce5a5347de0ce696b4963db91d69e5e600bd817
- `LIM-F2` ecc8d057ffbf26b6d22e0ecc4d07ac8f2e2d9d5164717b8b1c7ff52ee1a4d34b
- `LIM-Q` 1d8ed2e335ee0cf87b0f1cf5022282d95095f88cbbd3c1acf65e7eeb83616f9a
- `LIM-Q2` 1d8ed2e335ee0cf87b0f1cf5022282d95095f88cbbd3c1acf65e7eeb83616f9a
- `LIM-Q3` 1d8ed2e335ee0cf87b0f1cf5022282d95095f88cbbd3c1acf65e7eeb83616f9a
- `LIM-G` 2cc4da876d3d5769ad12789ac89a9437c037f5bcbe75d63532d55ad4b12cf40b
- `LIM-H` eed7044a3960c3e47079af86ce05f6f6580f9d1759ad0c87763b55095197ebe3
- `LIM-I` 3d9a317a649d698171e50b6e4522e048a0bc29559e26f4e14fd12c0743bb084d
- `LIM-I2` 62e466cc0a267d9908851b55d4094b1a2377f7fad6060717e5e1027ac4bd276f
- `LIM-J` 0cc32be04df1f8113d40bfa47dca250281360962d425b0abe484aa60c3763e8e
- `DIA-B` 6d3309b7c46bed01420a6e6e6947e80a844fd0cbc487985439212e3ab340a5f2
- `DIA-B2` 4f00f38406ed869d725aeea282050c62d5604efce4319816b34d297436535817
- `DIA-C` f17a446169f10c1d049288345f1656c364ed7a221ae86ff54731877bf7c2ed6f
- `DIA-C2` 004fb85ec2150cf2cc3ff7809576187757dc5def27213ce7b2a35b8acdeb62aa
- `LIM-A` 1705bfd1b2d1e9df6bfad04479e6353981b0b7f4496117ad2c74cd8c26183f95
- `LIM-B` 1dfb1da35145ccbcf615a2c482c2de50797aa7ad094c752599657ff2590038ed
- `LIM-C` fbe102cbe0f6cdfa3204ea7c0cc0886a8b239a533825e8314cf86f61b6875164
- `LIM-D` 047018a69bff8542fc55cdb37ed2ae5e080674ffad2a9d3e3c1e730cb5083e18
- `LIM-C2` a2b17c82a8ddb50a8023f95173be7831ef22f4de4a02f6c887bab4b24951ce20
- `LIM-D2` 6890e3d45962a3b2cd44ef6c27bfe09d4950e368ea4df3c7b7f226e676b9c5fd
- `DIA-D` e03588b193147fa49f971377c99c852387d11ea596cd5eae62a6eff1b21e4f1e (then fails)
- `DIA-A` -

## Appendix B: performance (generated by `mvn -Pperformance verify`)

Generated by `mvn -Pperformance verify`. Only candidates that passed every conformance gate are measured.

| Setting | Value |
|---|---|
| Java | 25.0.5.0.2 (OpenJDK 64-Bit Server VM) |
| Max heap | 64 MiB |
| OS | Mac OS X 27.2.1 aarch64 |
| Processors | 8 |
| Runs per input | 3 (median time, highest peak heap) |

- uniVocity 2.9.1: not measured, 5 conformance FAIL(s)

| Input | Bytes | SHA-256 | Expected | Candidate | Result | Median time | MB/s | Peak heap (upper bound) |
|---|---|---|---|---|---|---|---|---|
| valid-10MB — valid, mixed quoting and Unicode | 10000067 | `e977b372f414cf3b…` | VALID [] | FastCSV 4.4.1 | VALID [] | 0.04 s | 246 | 32 MiB |
| valid-100MB — valid, mixed quoting and Unicode | 100000052 | `bd0e039a757325b4…` | VALID [] | FastCSV 4.4.1 | VALID [] | 0.39 s | 257 | 58 MiB |
| valid-250MB — valid, mixed quoting and Unicode | 250000032 | `996fa80e3a10eb1b…` | VALID [] | FastCSV 4.4.1 | VALID [] | 0.98 s | 256 | 59 MiB |
| wide-50MB — valid, 1,000 columns per record | 50002001 | `6ab18169bbf4e775…` | VALID [] | FastCSV 4.4.1 | VALID [] | 0.18 s | 281 | 28 MiB |
| unterminated-quote-250MB — a quote opened on line 2 and never closed | 250000000 | `9b4f0c27b6f7906e…` | INVALID [FIELD_TOO_LARGE@2] | FastCSV 4.4.1 | INVALID [FIELD_TOO_LARGE@2] | 0.00 s | — (stops early) | 38 MiB |
| single-field-250MB — one 250 MB unquoted field | 250000000 | `680d42ca7c0b4546…` | INVALID [FIELD_TOO_LARGE@2] | FastCSV 4.4.1 | INVALID [FIELD_TOO_LARGE@2] | 0.00 s | — (stops early) | 38 MiB |
| huge-record-250MB — one record of 1,000,000-unit fields (each field legal) | 249001386 | `34071c0070954fa7…` | INVALID [RECORD_TOO_LARGE@2] | FastCSV 4.4.1 | INVALID [RECORD_TOO_LARGE@2] | 0.01 s | — (stops early) | 34 MiB |
| late-invalid-utf8-100MB — valid until an invalid byte on the last line | 100000073 | `3b28b5ad11b5c618…` | INVALID [INVALID_ENCODING@1190502] | FastCSV 4.4.1 | INVALID [INVALID_ENCODING@1190502] | 0.38 s | 261 | 59 MiB |
