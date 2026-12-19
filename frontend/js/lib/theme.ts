/**
 * 主题纯逻辑：读取、持久化、切换并应用亮/暗主题到根文档元素。
 *
 * 保持零 Vue 依赖，便于 Vitest 直接做纯单测。
 *
 * @author alex
 * @since 2026-12-19
 */
export const THEME_STORAGE_KEY = 'agentweb.theme';

export type ThemeMode = 'light' | 'dark';

interface StorageLike {
  getItem(key: string): string | null;
  setItem(key: string, value: string): void;
}

interface DocumentLike {
  documentElement: {
    classList: {
      toggle(token: string, force?: boolean): boolean;
    };
    setAttribute(name: string, value: string): void;
    style: {
      colorScheme: string;
    };
  };
}

function defaultStorage(): StorageLike | null {
  try {
    return typeof localStorage !== 'undefined' ? localStorage : null;
  } catch {
    return null;
  }
}

function defaultDocument(): DocumentLike | null {
  try {
    return typeof document !== 'undefined' ? document : null;
  } catch {
    return null;
  }
}

export function readStoredTheme(storage: StorageLike | null = defaultStorage()): ThemeMode {
  if (!storage) return 'light';
  try {
    return storage.getItem(THEME_STORAGE_KEY) === 'dark' ? 'dark' : 'light';
  } catch {
    return 'light';
  }
}

export function saveTheme(mode: ThemeMode, storage: StorageLike | null = defaultStorage()): void {
  if (!storage) return;
  try {
    storage.setItem(THEME_STORAGE_KEY, mode);
  } catch {
    // 隐私模式或存储配额异常时静默降级
  }
}

export function applyTheme(mode: ThemeMode, doc: DocumentLike | null = defaultDocument()): void {
  if (!doc) return;
  const isDark = mode === 'dark';
  doc.documentElement.classList.toggle('dark', isDark);
  doc.documentElement.setAttribute('data-theme', mode);
  doc.documentElement.style.colorScheme = mode;
}

export function toggleThemeMode(mode: ThemeMode): ThemeMode {
  return mode === 'dark' ? 'light' : 'dark';
}

export function initTheme(
  storage: StorageLike | null = defaultStorage(),
  doc: DocumentLike | null = defaultDocument(),
): ThemeMode {
  const mode = readStoredTheme(storage);
  applyTheme(mode, doc);
  return mode;
}
