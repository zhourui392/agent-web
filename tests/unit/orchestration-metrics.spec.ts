import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import {
  approvalStatusLabel,
  buildMetricsQueryParams,
  computeRuntimeDelta,
  formatLatencyMs,
  formatPercent,
  runtimeLabel,
  type RuntimeComparisonRow,
} from '../../frontend/js/lib/orchestration-metrics.js';

function runtimeRow(overrides: Partial<RuntimeComparisonRow>): RuntimeComparisonRow {
  return {
    agentType: 'CODEX',
    totalCount: 10,
    terminalCount: 10,
    succeededCount: 8,
    failedCount: 2,
    cancelledCount: 0,
    interruptedCount: 0,
    successRate: 0.8,
    avgDurationMs: 4000,
    p50DurationMs: 3500,
    p95DurationMs: 8000,
    verificationCheckedCount: 5,
    verificationPassedCount: 4,
    verificationPassRate: 0.8,
    retryCount: 1,
    scopeViolationCount: 0,
    mergeConflictCount: 0,
    ...overrides,
  };
}

describe('orchestration-metrics helpers', () => {
  it('formats percentages and handles empty denominators', () => {
    expect(formatPercent(0.75)).toBe('75%');
    expect(formatPercent(0.6667)).toBe('66.7%');
    expect(formatPercent(0, 0)).toBe('—');
    expect(formatPercent(null)).toBe('—');
  });

  it('formats latencies across ms, s, and m units', () => {
    expect(formatLatencyMs(null)).toBe('—');
    expect(formatLatencyMs(420)).toBe('420 ms');
    expect(formatLatencyMs(2500)).toBe('2.5 s');
    expect(formatLatencyMs(18200)).toBe('18 s');
    expect(formatLatencyMs(125000)).toBe('2m 5s');
    expect(formatLatencyMs(120000)).toBe('2m');
  });

  it('builds query params omitting empty and all filters', () => {
    expect(buildMetricsQueryParams({ days: 'all', workspaceMode: '', agentType: '' }).toString()).toBe('');
    const qs = buildMetricsQueryParams({ days: '30', workspaceMode: 'isolated_write', agentType: 'codex' });
    expect(qs.get('days')).toBe('30');
    expect(qs.get('workspaceMode')).toBe('ISOLATED_WRITE');
    expect(qs.get('agentType')).toBe('CODEX');
  });

  it('computes runtime delta when both Codex and Antigravity have terminal samples', () => {
    const missing = computeRuntimeDelta([runtimeRow({ agentType: 'CODEX' })]);
    expect(missing.hasBoth).toBe(false);
    expect(missing.summaryText).toContain('样本');

    const delta = computeRuntimeDelta([
      runtimeRow({ agentType: 'CODEX', successRate: 0.85, avgDurationMs: 5200 }),
      runtimeRow({ agentType: 'ANTIGRAVITY', successRate: 0.75, avgDurationMs: 3200 }),
    ]);
    expect(delta.hasBoth).toBe(true);
    expect(delta.successRateLeader).toBe('CODEX');
    expect(delta.successRateGapPct).toBe(10);
    expect(delta.fasterRuntime).toBe('ANTIGRAVITY');
    expect(delta.avgLatencyDiffMs).toBe(2000);
    expect(delta.summaryText).toContain('Codex 成功率高 10.0 个百分点');
    expect(delta.summaryText).toContain('Antigravity 平均快 2.0 s');
  });

  it('labels runtimes and plan approval statuses cleanly', () => {
    expect(runtimeLabel('CODEX')).toBe('Codex');
    expect(runtimeLabel('ANTIGRAVITY')).toBe('Antigravity');
    expect(approvalStatusLabel('PENDING_APPROVAL')).toBe('待审批');
    expect(approvalStatusLabel('NOT_REQUIRED')).toBe('自动执行');
  });

  it('wires sidebar navigation and admin page without forbidden terms', () => {
    const root = resolve(process.cwd(), '..');
    const shell = readFileSync(resolve(root, 'frontend/js/admin/AdminShell.vue'), 'utf8');
    expect(shell).toContain('index="orchestration-metrics"');
    expect(shell).toContain('编排观测');
    expect(shell).not.toContain('workflows');
    expect(shell).not.toContain('工作流');

    const page = readFileSync(resolve(root, 'frontend/js/admin/pages/OrchestrationMetrics.vue'), 'utf8');
    expect(page).toContain('active="orchestration-metrics"');
    expect(page).toContain('runtime-comparison-table');
    expect(page).not.toContain('v-html');
  });
});
