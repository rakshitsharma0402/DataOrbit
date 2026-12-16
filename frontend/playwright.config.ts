import { defineConfig, devices } from '@playwright/test';

/**
 * Browser end-to-end tests (book 8.6, issue #127). They run against a running deployment, not a dev
 * server: CI starts the Docker Compose package and points DATAORBIT_E2E_ORIGIN at its TLS proxy, so
 * the tests cover Caddy, the API and the web application together. See e2e/README.md.
 */
const origin = process.env.DATAORBIT_E2E_ORIGIN ?? 'https://localhost:8443';

export default defineConfig({
  testDir: './e2e',
  testMatch: '**/*.e2e.ts',
  fullyParallel: false,
  workers: 1,
  forbidOnly: process.env.CI !== undefined,
  retries: 0,
  timeout: 300_000,
  expect: { timeout: 15_000 },
  reporter: process.env.CI !== undefined ? [['list'], ['html', { open: 'never' }]] : 'list',
  use: {
    baseURL: origin,
    // The Compose package's default TLS mode issues the certificate from Caddy's own local CA, which
    // the browser does not trust; deploy/smoke-test.sh checks that certificate against that CA.
    ignoreHTTPSErrors: true,
    acceptDownloads: true,
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: [
    {
      name: 'chromium',
      use: {
        ...devices['Desktop Chrome'],
        ...(process.env.DATAORBIT_E2E_CHROMIUM === undefined
          ? {}
          : { launchOptions: { executablePath: process.env.DATAORBIT_E2E_CHROMIUM } }),
      },
    },
  ],
});
