# Browser end-to-end tests

Playwright tests of the v2 completion scenario (book sections 2.9 and 8.6), run in a real browser against a **running deployment**, not the Vite dev server. CI runs them in the `deployment` job against the Docker Compose package (`deploy/`), after the deployment checks and before the backup rehearsal, so the backup also covers what the tests created.

`lifecycle.e2e.ts` signs in as the first administrator, ingests a CSV file, reads its schema, quality report and profile, downloads it and checks its SHA-256, defines quality rules, ingests a second version, creates a SQL pipeline with a parameter, a quality check and a one-time schedule, waits for the scheduled run, follows the output back to the source file in the lineage graph, exports the Parquet output and downloads it with its checksum checked, and finds the steps in the audit log. Names carry a per-run suffix, so the scenario can run again on the same stack.

## Running locally

Start the Compose package (`deploy/README.md`), then from `frontend/`:

```sh
npx playwright install chromium        # once
DATAORBIT_E2E_PASSWORD_FILE=../deploy/secrets/admin_password npm run e2e
```

| Variable | Meaning | Default |
|---|---|---|
| `DATAORBIT_E2E_ORIGIN` | The deployment's public origin | `https://localhost:8443` |
| `DATAORBIT_E2E_USERNAME` | The administrator to sign in as | `admin` |
| `DATAORBIT_E2E_PASSWORD_FILE` | File holding that administrator's password | required |
| `DATAORBIT_E2E_CHROMIUM` | A Chromium executable to use instead of Playwright's download | unset |

The browser accepts the certificate of Caddy's local CA (`DATAORBIT_TLS=internal`) without checking it; `deploy/smoke-test.sh` checks that certificate. A failed run keeps a trace and a screenshot in `test-results/` (`npx playwright show-trace <trace.zip>`); in CI they are uploaded as the `playwright-report` artifact.
