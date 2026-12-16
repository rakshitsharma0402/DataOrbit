import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { expect, test, type Download, type Page } from '@playwright/test';

/**
 * The v2 completion scenario (book 2.9 and 8.6) through the browser, against a deployed stack: a
 * workspace user ingests a CSV file, reads its quality report and profile, defines quality rules and
 * ingests a second version, defines a SQL pipeline with a one-time schedule, waits for the scheduled
 * run, follows the output back to its source in the lineage graph, exports the output and downloads
 * it with its checksum checked, and finds every step in the audit log.
 */

const username = process.env.DATAORBIT_E2E_USERNAME ?? 'admin';
const passwordFile = process.env.DATAORBIT_E2E_PASSWORD_FILE;

/** A suffix that keeps asset and pipeline names unique when the scenario runs twice on one stack. */
const run = Date.now().toString(36);
const ordersAsset = `e2e-orders-${run}`;
const revenueAsset = `e2e-revenue-${run}`;
const pipelineName = `e2e-revenue-${run}`;

const ordersV1 = 'region,order_date,amount\nnorth,2026-12-01,10.50\nsouth,2026-12-01,20.00\nnorth,2026-12-02,7.25\n';
const ordersV2 = `${ordersV1}east,2026-12-03,0.50\nsouth,2026-12-03,12.00\n`;

function sha256(bytes: Buffer | string): string {
  return createHash('sha256').update(bytes).digest('hex');
}

async function downloadedBytes(download: Download): Promise<Buffer> {
  const path = await download.path();
  return readFileSync(path);
}

function csvFile(name: string, text: string) {
  return { name, mimeType: 'text/csv', buffer: Buffer.from(text, 'utf8') };
}

async function signIn(page: Page): Promise<void> {
  if (passwordFile === undefined) {
    throw new Error('Set DATAORBIT_E2E_PASSWORD_FILE to the deployment\'s admin_password secret.');
  }
  await page.goto('/');
  await expect(page).toHaveURL(/\/login/);
  await page.getByLabel('Username').fill(username);
  await page.getByLabel('Password').fill(readFileSync(passwordFile, 'utf8').trim());
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { level: 1, name: /^Overview of / })).toBeVisible();
}

async function ingest(page: Page, file: ReturnType<typeof csvFile>, target: { newAsset: string } | { existing: string }) {
  await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Ingestion' }).click();
  await page.getByRole('button', { name: 'New ingestion' }).click();
  await page.getByLabel('File').setInputFiles(file);
  if ('newAsset' in target) {
    await page.getByLabel('New asset name').fill(target.newAsset);
  } else {
    await page.getByLabel('Ingest into').selectOption({ label: 'A new version of an existing asset' });
    await page.getByLabel('Existing asset').selectOption({ label: target.existing });
  }
  await expect(page.getByText(/^Suggested from the start of the file: Comma/)).toBeVisible();
  await page.getByRole('button', { name: 'Upload and ingest' }).click();
  await expect(page.getByRole('heading', { level: 1, name: `Ingestion of ${file.name}` })).toBeVisible();
  await expect(page.getByText(/Job: Succeeded/)).toBeVisible({ timeout: 60_000 });
  await expect(page.getByText(/Result: Registered/)).toBeVisible();
}

test('a CSV goes from upload through a scheduled SQL pipeline to lineage, export and audit', async ({ page }) => {
  await signIn(page);

  await test.step('ingest a CSV file and read its quality report and profile', async () => {
    await ingest(page, csvFile('orders.csv', ordersV1), { newAsset: ordersAsset });
    await page.getByRole('link', { name: 'Open version 1 and its quality report' }).click();
    await expect(page.getByRole('heading', { level: 1, name: `${ordersAsset}, version 1` })).toBeVisible();
    const schema = page.getByRole('table', { name: 'Schema' });
    await expect(schema.getByRole('row', { name: 'order_date DATE' })).toBeVisible();
    await expect(schema.getByRole('row', { name: 'amount NUMBER' })).toBeVisible();
    const quality = page.getByRole('region', { name: 'Quality' });
    await expect(quality).toContainText(/Outcome: \W*Passed/);
    await expect(quality.getByText('Rows: 3')).toBeVisible();
    await expect(quality.getByRole('row', { name: /^amount 0 Yes 7\.25 20/ })).toBeVisible();

    const [download] = await Promise.all([page.waitForEvent('download'), page.getByRole('link', { name: 'Download' }).click()]);
    expect(sha256(await downloadedBytes(download))).toBe(sha256(ordersV1));
  });

  await test.step('define quality rules and ingest a second version', async () => {
    await page.getByRole('link', { name: `Back to ${ordersAsset}` }).click();
    const rules = page.getByRole('region', { name: 'Quality rules' });
    await rules.getByRole('button', { name: 'Edit rules' }).click();
    await rules.getByRole('button', { name: 'Add rule' }).click();
    const first = rules.getByRole('group', { name: 'Rule 1' });
    await first.getByLabel('Type').selectOption({ label: 'Not empty' });
    await first.getByLabel('Column').fill('region');
    await rules.getByRole('button', { name: 'Add rule' }).click();
    const second = rules.getByRole('group', { name: 'Rule 2' });
    await second.getByLabel('Type').selectOption({ label: 'Numeric range' });
    await second.getByLabel('Column').fill('amount');
    await second.getByLabel('Minimum').fill('0');
    await rules.getByRole('button', { name: 'Save rules' }).click();
    await expect(page.getByText('Quality rules saved as revision 1.')).toBeVisible();

    await ingest(page, csvFile('orders-2.csv', ordersV2), { existing: ordersAsset });
    await page.getByRole('link', { name: 'Open version 2 and its quality report' }).click();
    const quality = page.getByRole('region', { name: 'Quality' });
    await expect(quality).toContainText(/Outcome: \W*Passed/);
    await expect(quality).toContainText(/with rule revision 1/);
    await expect(quality.getByText('Rows: 5')).toBeVisible();
  });

  await test.step('define a SQL pipeline with a one-time schedule and wait for its run', async () => {
    const at = new Date(Date.now() + 30_000).toISOString().replace(/\.\d{3}Z$/, 'Z');
    const definition = [
      'schemaVersion: 1',
      `name: ${pipelineName}`,
      'parameters:',
      '  min_amount: { type: number, default: 0 }',
      'inputs:',
      `  orders: { asset: ${ordersAsset} }`,
      'outputs:',
      `  revenue: { asset: ${revenueAsset}, format: parquet }`,
      'schedules:',
      `  - at: "${at}"`,
      '    parameters: { min_amount: 1 }',
      'nodes:',
      '  - id: summarize',
      '    type: sql',
      '    inputs: [orders]',
      '    query: >-',
      '      SELECT region, count(*) AS order_count, sum(amount) AS revenue',
      '      FROM orders WHERE amount >= $min_amount GROUP BY region ORDER BY region',
      '  - id: check',
      '    type: quality',
      '    inputs: [summarize]',
      '    rules:',
      '      - rule: notNull',
      '        columns: [region]',
      '  - id: save',
      '    type: write',
      '    inputs: [summarize]',
      '    dependsOn: [check]',
      '    output: revenue',
      '',
    ].join('\n');

    await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Pipelines' }).click();
    await page.getByRole('button', { name: 'New pipeline' }).click();
    await page.getByLabel('Definition').fill(definition);
    await page.getByRole('button', { name: 'Check' }).click();
    await page.getByRole('button', { name: 'Create pipeline' }).click();
    await expect(page.getByRole('heading', { level: 1, name: pipelineName })).toBeVisible();
    await expect(page.getByText('Version 1 (active)')).toBeVisible();

    await page.getByRole('tab', { name: 'Schedules' }).click();
    await expect(page.getByRole('tabpanel', { name: 'Schedules' })).toContainText(/Once/i);

    // The schedule fires within one schedule interval (15 seconds) after its instant.
    await page.getByRole('tab', { name: 'Runs' }).click();
    const runs = page.getByRole('tabpanel', { name: 'Runs' });
    await expect(async () => {
      await page.reload();
      await page.getByRole('tab', { name: 'Runs' }).click();
      await expect(runs.getByText('Succeeded')).toBeVisible({ timeout: 2_000 });
    }).toPass({ timeout: 120_000, intervals: [5_000] });
    await runs.getByRole('link').first().click();
    await expect(page.getByRole('heading', { level: 1, name: new RegExp(`^Run of ${pipelineName} at `) })).toBeVisible();
    await expect(page.getByRole('main').getByRole('status').first()).toContainText('State: Succeeded');
    const details = page.getByRole('region', { name: 'Details' });
    await expect(details).toContainText('Trigger');
    await expect(details).toContainText('Schedule');
    await expect(details).toContainText('min_amount = 1');
    await expect(page.getByRole('region', { name: 'Steps' })).toContainText('notNull (region): PASSED');
  });

  await test.step('follow the output back to its source in the lineage graph', async () => {
    await page.getByRole('link', { name: 'Output revenue' }).click();
    await expect(page.getByRole('heading', { level: 1, name: revenueAsset })).toBeVisible();
    await page.getByRole('table', { name: `Versions of ${revenueAsset}` }).getByRole('link', { name: '1', exact: true }).click();
    await expect(page.getByRole('heading', { level: 1, name: `${revenueAsset}, version 1` })).toBeVisible();
    await page.getByRole('link', { name: 'Show the lineage graph' }).click();
    await expect(page.getByRole('heading', { level: 1, name: `Lineage of ${revenueAsset}, version 1` })).toBeVisible();
    await expect(page.getByRole('img', { name: 'Lineage graph' })).toBeVisible();
    const text = page.getByRole('list').filter({ hasText: 'was derived from' });
    await expect(text).toContainText(`${ordersAsset}, version 2`);
    await page.getByLabel('Direction').selectOption({ label: 'Sources only' });
    await page.getByLabel('Steps away').selectOption('2');
    await expect(page.getByText(/was ingested from file-upload:orders-2\.csv/)).toBeVisible();
  });

  let exportedSha = '';
  await test.step('export the output and download it with its checksum checked', async () => {
    await page.getByRole('link', { name: 'Back to version 1' }).click();
    const exports = page.getByRole('region', { name: 'Exports' });
    await exports.getByRole('button', { name: 'Export' }).click();
    const dialog = page.getByRole('dialog');
    await dialog.getByRole('button', { name: 'Export' }).click();
    await expect(page.getByText('Export requested.')).toBeVisible();
    await exports.getByRole('link', { name: 'Delivery history' }).click();
    const row = page.getByRole('table', { name: 'Delivery history' }).getByRole('row')
      .filter({ hasText: `${revenueAsset}, version 1` });
    await expect(async () => {
      await page.reload();
      await expect(row).toContainText('Delivered', { timeout: 2_000 });
    }).toPass({ timeout: 60_000, intervals: [2_000] });
    exportedSha = (await row.locator('code').first().innerText()).trim();
    const [download] = await Promise.all([page.waitForEvent('download'), row.getByRole('link', { name: /^Download/ }).click()]);
    const bytes = await downloadedBytes(download);
    expect(sha256(bytes)).toBe(exportedSha);
    // Parquet files start and end with the magic bytes PAR1.
    expect(bytes.subarray(0, 4).toString('latin1')).toBe('PAR1');
  });

  await test.step('find every step in the audit log', async () => {
    await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Audit log' }).click();
    const log = page.getByRole('main');
    await expect(log.getByRole('heading', { level: 1, name: 'Audit log' })).toBeVisible();
    // Audit records follow the events through the outbox, so they can lag the actions by a moment.
    await expect(async () => {
      await page.reload();
      const table = log.getByRole('table');
      for (const action of ['Quality rules changed', 'Pipeline created', 'Export requested', 'Export delivered', 'File downloaded']) {
        await expect(table).toContainText(action, { timeout: 2_000 });
      }
    }).toPass({ timeout: 60_000, intervals: [2_000] });
  });
});
