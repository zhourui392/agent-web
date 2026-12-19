/**
 * 全站单例主题 composable：默认浅色，支持切换深色、localStorage 持久化及多标签页同步。
 *
 * @author alex
 * @since 2026-12-19
 */
import { computed, ref, type ComputedRef, type Ref } from 'vue';
import {
  THEME_STORAGE_KEY,
  applyTheme,
  initTheme,
  saveTheme,
  toggleThemeMode,
  type ThemeMode,
} from '../lib/theme.js';

const theme = ref<ThemeMode>(initTheme());
let listenerAttached = false;

function ensureStorageListener(): void {
  if (listenerAttached || typeof window === 'undefined') return;
  listenerAttached = true;
  window.addEventListener('storage', (event: StorageEvent) => {
    if (event.key !== THEME_STORAGE_KEY) return;
    const next: ThemeMode = event.newValue === 'dark' ? 'dark' : 'light';
    theme.value = next;
    applyTheme(next);
  });
}

export function useTheme(): {
  theme: Ref<ThemeMode>;
  isDark: ComputedRef<boolean>;
  setTheme: (mode: ThemeMode) => void;
  toggleTheme: () => void;
} {
  ensureStorageListener();

  const isDark = computed(() => theme.value === 'dark');

  const setTheme = (mode: ThemeMode): void => {
    const normalized: ThemeMode = mode === 'dark' ? 'dark' : 'light';
    theme.value = normalized;
    saveTheme(normalized);
    applyTheme(normalized);
  };

  const toggleTheme = (): void => {
    setTheme(toggleThemeMode(theme.value));
  };

  return { theme, isDark, setTheme, toggleTheme };
}
