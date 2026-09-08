/**
 * T15：交付面板可达性与操作入口契约。
 *
 * @author alex
 * @since 2026-09-08
 */
import { readFile } from 'node:fs/promises';
import { describe, expect, it } from 'vitest';

async function source(relativePath: string): Promise<string> {
  return readFile(new URL(`../../${relativePath}`, import.meta.url), 'utf8');
}

describe('Workbench delivery panel reachability (T15)', () => {
  it('exposes confirm, refresh, conflict recovery and scrollable content hooks', async () => {
    const panel = await source(
      'frontend/js/components/WorkbenchDeliveryPanel.vue',
    );
    const page = await source('frontend/js/pages/Workbench.vue');

    expect(panel).toContain('data-test="workbench-delivery-panel"');
    expect(panel).toContain('data-test="workbench-delivery-refresh"');
    expect(panel).toContain('data-test="workbench-delivery-confirm"');
    expect(panel).toContain('data-test="workbench-delivery-candidates"');
    expect(panel).toContain('data-test="workbench-delivery-questions"');
    expect(panel).toContain('data-test="workbench-delivery-recover"');
    expect(panel).toContain('data-test="workbench-delivery-newer-candidate"');
    expect(panel).toContain('确认并进入技术设计');
    expect(panel).toContain('max-height');
    expect(panel).toContain('overflow-y: auto');
    expect(panel).toContain('workbench-delivery-candidates');
    expect(page).toContain('<workbench-delivery-panel');
    expect(page).toContain('useWorkbenchDelivery');
    expect(page).toContain('refreshDelivery');
  });

  it('restores pending handoff from session storage on refresh', async () => {
    const composable = await source(
      'frontend/js/composables/useWorkbenchDelivery.ts',
    );
    expect(composable).toContain('restorePendingHandoff');
    expect(composable).toContain('handoffRecoveryStorageKey');
    expect(composable).toContain('sessionStorage');
    expect(composable).toContain('getDeliveryHandoff');
  });
});
