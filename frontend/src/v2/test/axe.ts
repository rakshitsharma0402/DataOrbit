import axe from 'axe-core';
import { expect } from 'vitest';

/**
 * Runs axe-core on rendered markup and fails on any violation. Colour contrast cannot be computed
 * in jsdom (no layout or computed colours), so it is checked on the theme tokens instead
 * (theme/tokens.test.ts).
 */
export async function expectNoAxeViolations(container: Element): Promise<void> {
  const results = await axe.run(container, { rules: { 'color-contrast': { enabled: false } } });
  const summary = results.violations.map(
    (violation) => `${violation.id}: ${violation.help} (${violation.nodes.map((node) => node.target.join(' ')).join(', ')})`,
  );
  expect(summary).toEqual([]);
}
