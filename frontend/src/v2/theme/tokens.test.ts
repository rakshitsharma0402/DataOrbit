import { describe, expect, it } from 'vitest';

import { type ColorToken, contrast, palettes, type ThemeName } from './tokens.ts';

/** Text pairs need 4.5:1 (WCAG 1.4.3); control boundaries and focus need 3:1 (1.4.11). */
const textPairs: readonly (readonly [ColorToken, ColorToken])[] = [
  ['text', 'background'],
  ['text', 'surface'],
  ['text', 'surfaceRaised'],
  ['textMuted', 'background'],
  ['textMuted', 'surface'],
  ['textMuted', 'surfaceRaised'],
  ['accent', 'background'],
  ['accent', 'surface'],
  ['onAccent', 'accent'],
  ['danger', 'background'],
  ['onDanger', 'danger'],
  ['successText', 'successBackground'],
  ['warningText', 'warningBackground'],
  ['dangerText', 'dangerBackground'],
  ['infoText', 'infoBackground'],
  ['neutralText', 'neutralBackground'],
];
const nonTextPairs: readonly (readonly [ColorToken, ColorToken])[] = [
  ['border', 'background'],
  ['border', 'surface'],
  ['border', 'surfaceRaised'],
  ['focus', 'background'],
  ['focus', 'surface'],
  ['focus', 'surfaceRaised'],
];

describe.each<ThemeName>(['light', 'dark'])('the %s theme', (theme) => {
  const palette = palettes[theme];

  it.each(textPairs)('%s on %s has text contrast of at least 4.5:1', (foreground, background) => {
    expect(contrast(palette[foreground], palette[background])).toBeGreaterThanOrEqual(4.5);
  });

  it.each(nonTextPairs)('%s on %s has non-text contrast of at least 3:1', (foreground, background) => {
    expect(contrast(palette[foreground], palette[background])).toBeGreaterThanOrEqual(3);
  });
});

describe('contrast', () => {
  it('matches the WCAG reference values', () => {
    expect(contrast('#000000', '#ffffff')).toBeCloseTo(21, 5);
    expect(contrast('#ffffff', '#ffffff')).toBeCloseTo(1, 5);
    expect(contrast('#767676', '#ffffff')).toBeCloseTo(4.54, 2);
  });
});
