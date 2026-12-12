import { useCallback, useEffect, useState } from 'react';

import { applyTheme, type ThemeName } from './tokens.ts';

export type ThemeChoice = 'system' | ThemeName;

const STORAGE_KEY = 'dataorbit.theme';
const DARK_QUERY = '(prefers-color-scheme: dark)';

function storedChoice(): ThemeChoice {
  const value = window.localStorage.getItem(STORAGE_KEY);
  return value === 'light' || value === 'dark' ? value : 'system';
}

function systemTheme(): ThemeName {
  return typeof window.matchMedia === 'function' && window.matchMedia(DARK_QUERY).matches ? 'dark' : 'light';
}

/**
 * The theme follows the operating system by default, with a manual choice kept in local storage
 * (specification 09, principle 5).
 */
export function useTheme(): { choice: ThemeChoice; theme: ThemeName; choose: (choice: ThemeChoice) => void } {
  const [choice, setChoice] = useState<ThemeChoice>(storedChoice);
  const [system, setSystem] = useState<ThemeName>(systemTheme);
  const theme = choice === 'system' ? system : choice;

  useEffect(() => {
    if (typeof window.matchMedia !== 'function') {
      return undefined;
    }
    const query = window.matchMedia(DARK_QUERY);
    const changed = () => {
      setSystem(query.matches ? 'dark' : 'light');
    };
    query.addEventListener('change', changed);
    return () => {
      query.removeEventListener('change', changed);
    };
  }, []);

  useEffect(() => {
    applyTheme(document.documentElement, theme);
  }, [theme]);

  const choose = useCallback((next: ThemeChoice) => {
    if (next === 'system') {
      window.localStorage.removeItem(STORAGE_KEY);
    } else {
      window.localStorage.setItem(STORAGE_KEY, next);
    }
    setChoice(next);
  }, []);

  return { choice, theme, choose };
}
