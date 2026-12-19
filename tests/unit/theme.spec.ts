import { describe, expect, it } from 'vitest';
import {
  THEME_STORAGE_KEY,
  applyTheme,
  initTheme,
  readStoredTheme,
  saveTheme,
  toggleThemeMode,
} from '../../frontend/js/lib/theme.js';

function createMemoryStorage(initial: Record<string, string> = {}) {
  const data = new Map(Object.entries(initial));
  return {
    getItem: (key: string) => data.get(key) ?? null,
    setItem: (key: string, value: string) => { data.set(key, value); },
  };
}

function createFakeDoc() {
  const classes = new Set<string>();
  const attrs = new Map<string, string>();
  const style = { colorScheme: '' };
  return {
    classes,
    attrs,
    style,
    documentElement: {
      classList: {
        toggle: (token: string, force?: boolean) => {
          const shouldAdd = force ?? !classes.has(token);
          if (shouldAdd) classes.add(token);
          else classes.delete(token);
          return shouldAdd;
        },
      },
      setAttribute: (name: string, value: string) => { attrs.set(name, value); },
      style,
    },
  };
}

describe('theme lib', () => {
  it('defaults to light when storage is empty or holds unknown values', () => {
    expect(readStoredTheme(createMemoryStorage())).toBe('light');
    expect(readStoredTheme(createMemoryStorage({ [THEME_STORAGE_KEY]: 'sepia' }))).toBe('light');
    expect(readStoredTheme(createMemoryStorage({ [THEME_STORAGE_KEY]: 'dark' }))).toBe('dark');
  });

  it('falls back to light when storage throws', () => {
    const throwingStorage = {
      getItem: () => { throw new Error('blocked'); },
      setItem: () => { throw new Error('blocked'); },
    };
    expect(readStoredTheme(throwingStorage)).toBe('light');
    expect(() => saveTheme('dark', throwingStorage)).not.toThrow();
  });

  it('toggles theme mode symmetrically', () => {
    expect(toggleThemeMode('light')).toBe('dark');
    expect(toggleThemeMode('dark')).toBe('light');
  });

  it('applies dark class, data-theme and colorScheme on documentElement', () => {
    const doc = createFakeDoc();
    applyTheme('dark', doc);
    expect(doc.classes.has('dark')).toBe(true);
    expect(doc.attrs.get('data-theme')).toBe('dark');
    expect(doc.style.colorScheme).toBe('dark');

    applyTheme('light', doc);
    expect(doc.classes.has('dark')).toBe(false);
    expect(doc.attrs.get('data-theme')).toBe('light');
    expect(doc.style.colorScheme).toBe('light');
  });

  it('initTheme reads stored mode and applies it immediately', () => {
    const storage = createMemoryStorage({ [THEME_STORAGE_KEY]: 'dark' });
    const doc = createFakeDoc();
    const resolved = initTheme(storage, doc);
    expect(resolved).toBe('dark');
    expect(doc.classes.has('dark')).toBe(true);
  });
});
