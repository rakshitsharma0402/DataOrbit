/**
 * Design tokens of the v2 design system (specification 09, principles 1 and 5). Both themes are
 * built from the same token names; {@link applyTheme} writes them as CSS custom properties, and the
 * contrast test checks every text and control pair against WCAG 2.2 AA in both themes.
 */
export const colorTokens = [
  'background',
  'surface',
  'surfaceRaised',
  'text',
  'textMuted',
  'border',
  'focus',
  'accent',
  'onAccent',
  'danger',
  'onDanger',
  'successText',
  'successBackground',
  'warningText',
  'warningBackground',
  'dangerText',
  'dangerBackground',
  'infoText',
  'infoBackground',
  'neutralText',
  'neutralBackground',
] as const;

export type ColorToken = (typeof colorTokens)[number];
export type Palette = Readonly<Record<ColorToken, string>>;
export type ThemeName = 'light' | 'dark';

export const palettes: Readonly<Record<ThemeName, Palette>> = {
  light: {
    background: '#ffffff',
    surface: '#f4f6f9',
    surfaceRaised: '#ffffff',
    text: '#1b1f24',
    textMuted: '#4a5361',
    border: '#6b7383',
    focus: '#1d4ed8',
    accent: '#1d4ed8',
    onAccent: '#ffffff',
    danger: '#b42318',
    onDanger: '#ffffff',
    successText: '#0e5a30',
    successBackground: '#e6f5ec',
    warningText: '#7a4100',
    warningBackground: '#fdf1dc',
    dangerText: '#9b1c13',
    dangerBackground: '#fdecea',
    infoText: '#1a43b8',
    infoBackground: '#e8eefc',
    neutralText: '#363d48',
    neutralBackground: '#eceff3',
  },
  dark: {
    background: '#0f1115',
    surface: '#181b21',
    surfaceRaised: '#20242c',
    text: '#e8eaed',
    textMuted: '#aab2bd',
    border: '#8b94a1',
    focus: '#8ab4ff',
    accent: '#8ab4ff',
    onAccent: '#0f1115',
    danger: '#ff8a80',
    onDanger: '#0f1115',
    successText: '#86e0aa',
    successBackground: '#12301f',
    warningText: '#f7c46e',
    warningBackground: '#36270c',
    dangerText: '#ffaaa3',
    dangerBackground: '#3a1714',
    infoText: '#a9c6ff',
    infoBackground: '#172540',
    neutralText: '#d3d8de',
    neutralBackground: '#2a2f38',
  },
};

/** Spacing, type, radius and elevation, the same in both themes. */
export const scaleTokens: Readonly<Record<string, string>> = {
  'space-1': '0.25rem',
  'space-2': '0.5rem',
  'space-3': '0.75rem',
  'space-4': '1rem',
  'space-6': '1.5rem',
  'space-8': '2rem',
  'font-sm': '0.875rem',
  'font-md': '1rem',
  'font-lg': '1.25rem',
  'font-xl': '1.5rem',
  radius: '0.375rem',
  'shadow-raised': '0 1px 3px rgb(0 0 0 / 0.25)',
};

/** The CSS custom property of a token: {@code accent} becomes {@code --do-accent}. */
export function cssVariable(token: string): string {
  return `--do-${token.replace(/[A-Z]/g, (c) => `-${c.toLowerCase()}`)}`;
}

/** Writes a theme's tokens on an element (the document root in the app). */
export function applyTheme(element: HTMLElement, theme: ThemeName): void {
  element.dataset['theme'] = theme;
  element.style.colorScheme = theme;
  for (const token of colorTokens) {
    element.style.setProperty(cssVariable(token), palettes[theme][token]);
  }
  for (const [token, value] of Object.entries(scaleTokens)) {
    element.style.setProperty(cssVariable(token), value);
  }
}

/** Relative luminance of a #rrggbb colour (WCAG 2.2). */
export function luminance(hex: string): number {
  const channels = [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255);
  const [r = 0, g = 0, b = 0] = channels.map((c) => (c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4));
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

/** WCAG contrast ratio of two #rrggbb colours, from 1 to 21. */
export function contrast(a: string, b: string): number {
  const [light, dark] = [luminance(a), luminance(b)].sort((x, y) => y - x) as [number, number];
  return (light + 0.05) / (dark + 0.05);
}
