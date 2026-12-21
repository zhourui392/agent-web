import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

describe('history sidebar layout regression guard', () => {
  const root = resolve(process.cwd(), '..');
  const appVue = readFileSync(resolve(root, 'frontend/js/App.vue'), 'utf8');
  const appCss = readFileSync(resolve(root, 'frontend/public/css/app.css'), 'utf8');
  const indexHtml = readFileSync(resolve(root, 'frontend/index.html'), 'utf8');

  it('uses dynamic View icon component instead of SVG-shadowed <view /> tag', () => {
    expect(appVue).not.toMatch(/<el-icon>\s*<view\s*\/>\s*<\/el-icon>/);
    expect(appVue).toContain("<component :is=\"'View'\" />");
  });

  it('renders modeDisplayName in its own .history-mode-row outside .history-title', () => {
    const titleBlocks = [...appVue.matchAll(/<div class="history-title">([\s\S]*?)<\/div>/g)];
    expect(titleBlocks.length).toBeGreaterThanOrEqual(2);
    for (const block of titleBlocks) {
      expect(block[1]).not.toContain('modeDisplayName');
    }
    expect(appVue).toContain('class="history-mode-row"');
    expect(appVue).toContain('class="history-mode-tag"');
  });

  it('applies truncation styles and keeps floating actions clickable for E2E', () => {
    expect(appCss).toMatch(/\.history-title-text\s*\{[^}]*min-width:\s*0;[^}]*text-overflow:\s*ellipsis;/s);
    expect(appCss).toMatch(/\.history-meta-text\s*\{[^}]*min-width:\s*0;[^}]*text-overflow:\s*ellipsis;/s);
    const actionBlock = appCss.match(/\.history-item-actions\s*\{([\s\S]*?)\}/);
    expect(actionBlock).not.toBeNull();
    expect(actionBlock![1]).toContain('position: absolute');
    expect(actionBlock![1]).not.toContain('pointer-events: none');
    expect(indexHtml).toContain('css/app.css?v=20261221');
  });
});
