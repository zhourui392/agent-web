/**
 * Pure types and formatting helpers for orchestration observability metrics
 * and multi-runtime comparison (Codex vs Antigravity).
 *
 * @author zhourui
 * @since 2026-12-20
 */

export interface RuntimeComparisonRow {
  agentType: string;
  totalCount: number;
  terminalCount: number;
  succeededCount: number;
  failedCount: number;
  cancelledCount: number;
  interruptedCount: number;
  successRate: number;
  avgDurationMs: number | null;
  p50DurationMs: number | null;
  p95DurationMs: number | null;
  verificationCheckedCount: number;
  verificationPassedCount: number;
  verificationPassRate: number;
  retryCount: number;
  scopeViolationCount: number;
  mergeConflictCount: number;
}

export interface RolePerformanceRow {
  roleMention: string;
  displayName: string;
  agentType: string;
  totalCount: number;
  succeededCount: number;
  failedCount: number;
  successRate: number;
  avgDurationMs: number | null;
  verificationCheckedCount: number;
  verificationPassedCount: number;
  scopeViolationCount: number;
}

export interface DailyTrendRow {
  date: string;
  totalCount: number;
  succeededCount: number;
  failedCount: number;
  codexCount: number;
  antigravityCount: number;
}

export interface RecentFailureRow {
  delegationId: string;
  parentRunId: string;
  sessionId: string | null;
  roleMention: string;
  agentType: string;
  status: string;
  failureCode: string | null;
  publicError: string | null;
  createdAt: number;
  durationMs: number | null;
}

export interface OrchestrationMetricsOverview {
  totalDelegations: number;
  terminalDelegations: number;
  activeDelegations: number;
  succeededCount: number;
  failedCount: number;
  cancelledCount: number;
  interruptedCount: number;
  successRate: number;
  retryTotalCount: number;
  autoRetryCount: number;
  manualRetryCount: number;
  autoDispatchedCount: number;
  verificationCheckedCount: number;
  verificationPassedCount: number;
  verificationPassRate: number;
  scopeViolationCount: number;
  mergeConflictCount: number;
  avgDurationMs: number | null;
  p50DurationMs: number | null;
  p95DurationMs: number | null;
  runtimeComparison: RuntimeComparisonRow[];
  roleBreakdown: RolePerformanceRow[];
  dailyTrend: DailyTrendRow[];
  failureByCode: Record<string, number>;
  planApprovalBreakdown: Record<string, number>;
  recentFailures: RecentFailureRow[];
}

export interface OrchestrationMetricsFilter {
  days?: string;
  workspaceMode?: string;
  agentType?: string;
}

export interface RuntimeDeltaSummary {
  hasBoth: boolean;
  successRateLeader: 'CODEX' | 'ANTIGRAVITY' | 'TIE' | null;
  successRateGapPct: number | null;
  fasterRuntime: 'CODEX' | 'ANTIGRAVITY' | 'TIE' | null;
  avgLatencyDiffMs: number | null;
  summaryText: string;
}

/** Formats a ratio (0..1) as a human-readable percentage string. */
export function formatPercent(rate: number | null | undefined, denominator?: number): string {
  if (denominator !== undefined && denominator <= 0) {
    return '—';
  }
  if (rate == null || Number.isNaN(rate)) {
    return '—';
  }
  const pct = rate * 100;
  return `${pct % 1 === 0 ? pct.toFixed(0) : pct.toFixed(1)}%`;
}

/** Formats a latency in milliseconds cleanly into ms / s / m. */
export function formatLatencyMs(ms: number | null | undefined): string {
  if (ms == null || Number.isNaN(ms) || ms < 0) {
    return '—';
  }
  if (ms < 1000) {
    return `${Math.round(ms)} ms`;
  }
  const seconds = ms / 1000;
  if (seconds < 60) {
    return `${seconds.toFixed(seconds < 10 ? 1 : 0)} s`;
  }
  const minutes = Math.floor(seconds / 60);
  const remainSec = Math.round(seconds % 60);
  return remainSec > 0 ? `${minutes}m ${remainSec}s` : `${minutes}m`;
}

/** Builds URLSearchParams for `/api/metrics/orchestration/overview`. */
export function buildMetricsQueryParams(filter: OrchestrationMetricsFilter): URLSearchParams {
  const params = new URLSearchParams();
  if (filter.days && filter.days !== 'all') {
    const num = Number(filter.days);
    if (Number.isFinite(num) && num >= 1) {
      params.set('days', String(Math.round(num)));
    }
  }
  if (filter.workspaceMode && filter.workspaceMode.trim()) {
    params.set('workspaceMode', filter.workspaceMode.trim().toUpperCase());
  }
  if (filter.agentType && filter.agentType.trim()) {
    params.set('agentType', filter.agentType.trim().toUpperCase());
  }
  return params;
}

/** Summarizes head-to-head deltas between Codex and Antigravity rows. */
export function computeRuntimeDelta(rows: RuntimeComparisonRow[]): RuntimeDeltaSummary {
  const codex = rows.find((r) => r.agentType.toUpperCase() === 'CODEX');
  const anti = rows.find((r) => r.agentType.toUpperCase() === 'ANTIGRAVITY');
  if (!codex || !anti || codex.terminalCount === 0 || anti.terminalCount === 0) {
    return {
      hasBoth: false,
      successRateLeader: null,
      successRateGapPct: null,
      fasterRuntime: null,
      avgLatencyDiffMs: null,
      summaryText: '当前筛选条件下暂无完整的 Codex 与 Antigravity 双运行时终态样本，无法生成对比差值。',
    };
  }

  const gapPct = Math.round((codex.successRate - anti.successRate) * 1000) / 10;
  let successRateLeader: RuntimeDeltaSummary['successRateLeader'] = 'TIE';
  if (gapPct > 0) {
    successRateLeader = 'CODEX';
  } else if (gapPct < 0) {
    successRateLeader = 'ANTIGRAVITY';
  }

  let fasterRuntime: RuntimeDeltaSummary['fasterRuntime'] = null;
  let avgLatencyDiffMs: number | null = null;
  if (codex.avgDurationMs != null && anti.avgDurationMs != null) {
    avgLatencyDiffMs = Math.round(codex.avgDurationMs - anti.avgDurationMs);
    if (avgLatencyDiffMs < 0) {
      fasterRuntime = 'CODEX';
    } else if (avgLatencyDiffMs > 0) {
      fasterRuntime = 'ANTIGRAVITY';
    } else {
      fasterRuntime = 'TIE';
    }
  }

  const parts: string[] = [];
  if (successRateLeader === 'TIE') {
    parts.push(`成功率持平（${formatPercent(codex.successRate)}）`);
  } else {
    parts.push(`${runtimeLabel(successRateLeader)} 成功率高 ${Math.abs(gapPct).toFixed(1)} 个百分点`);
  }
  if (fasterRuntime === 'TIE') {
    parts.push('平均耗时持平');
  } else if (fasterRuntime != null && avgLatencyDiffMs != null) {
    parts.push(`${runtimeLabel(fasterRuntime)} 平均快 ${formatLatencyMs(Math.abs(avgLatencyDiffMs))}`);
  }
  return {
    hasBoth: true,
    successRateLeader,
    successRateGapPct: Math.abs(gapPct),
    fasterRuntime,
    avgLatencyDiffMs: avgLatencyDiffMs == null ? null : Math.abs(avgLatencyDiffMs),
    summaryText: `双运行时对比：${parts.join('，')}。`,
  };
}

/** Human-friendly runtime badge label. */
export function runtimeLabel(agentType: string): string {
  const upper = (agentType || '').toUpperCase();
  if (upper === 'CODEX') {
    return 'Codex';
  }
  if (upper === 'ANTIGRAVITY') {
    return 'Antigravity';
  }
  return agentType || '未知';
}

/** Human-friendly approval status label. */
export function approvalStatusLabel(status: string): string {
  const labels: Record<string, string> = {
    NOT_REQUIRED: '自动执行',
    PENDING_APPROVAL: '待审批',
    APPROVED: '已批准',
    REJECTED: '已驳回',
  };
  return labels[status] || status;
}
