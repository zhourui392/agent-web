/**
 * Pure orchestration policy form state, normalization, and validation helpers.
 *
 * @author zhourui
 * @since 2026-12-19
 */

export type OrchestrationRoleScopeMode = 'ALL_GRANTED' | 'ALLOW_LIST';
export type OrchestrationIntegrationMode = 'AUTO_INTEGRATE_NO_PUSH' | 'MANUAL_REVIEW';

export interface OrchestrationPolicyDto {
  enabled: boolean;
  roleScopeMode: OrchestrationRoleScopeMode;
  allowedAgentIds: string[];
  maxConcurrentDelegations: number;
  maxTotalDelegations: number;
  maxDelegationTimeoutSeconds: number;
  integrationMode: OrchestrationIntegrationMode;
}

export interface OrchestrationPolicyFormState {
  enabled: boolean;
  roleScopeMode: OrchestrationRoleScopeMode;
  allowedAgentIds: string[];
  maxConcurrentDelegations: number;
  maxTotalDelegations: number;
  maxDelegationTimeoutSeconds: number;
  integrationMode: OrchestrationIntegrationMode;
}

export type OrchestrationPolicyBuildResult =
  | { ok: true; payload: OrchestrationPolicyDto | null }
  | { ok: false; error: string };

const MIN_CONCURRENT = 1;
const MAX_CONCURRENT = 6;
const DEFAULT_CONCURRENT = 3;
const MIN_TOTAL = 1;
const MAX_TOTAL = 30;
const DEFAULT_TOTAL = 12;
const MIN_TIMEOUT_SECONDS = 30;
const MAX_TIMEOUT_SECONDS = 7200;
const DEFAULT_TIMEOUT_SECONDS = 900;

export function defaultOrchestrationPolicyForm(): OrchestrationPolicyFormState {
  return {
    enabled: false,
    roleScopeMode: 'ALL_GRANTED',
    allowedAgentIds: [],
    maxConcurrentDelegations: DEFAULT_CONCURRENT,
    maxTotalDelegations: DEFAULT_TOTAL,
    maxDelegationTimeoutSeconds: DEFAULT_TIMEOUT_SECONDS,
    integrationMode: 'AUTO_INTEGRATE_NO_PUSH',
  };
}

export function fromApiOrchestrationPolicy(
  policy: OrchestrationPolicyDto | null | undefined,
): OrchestrationPolicyFormState {
  if (!policy) return defaultOrchestrationPolicyForm();
  return {
    enabled: Boolean(policy.enabled),
    roleScopeMode: policy.roleScopeMode === 'ALLOW_LIST' ? 'ALLOW_LIST' : 'ALL_GRANTED',
    allowedAgentIds: normalizeAgentIds(policy.allowedAgentIds),
    maxConcurrentDelegations: finiteOrDefault(policy.maxConcurrentDelegations, DEFAULT_CONCURRENT),
    maxTotalDelegations: finiteOrDefault(policy.maxTotalDelegations, DEFAULT_TOTAL),
    maxDelegationTimeoutSeconds: finiteOrDefault(
      policy.maxDelegationTimeoutSeconds,
      DEFAULT_TIMEOUT_SECONDS,
    ),
    integrationMode: policy.integrationMode === 'MANUAL_REVIEW'
      ? 'MANUAL_REVIEW'
      : 'AUTO_INTEGRATE_NO_PUSH',
  };
}

export function buildOrchestrationPolicyPayload(
  form: OrchestrationPolicyFormState,
): OrchestrationPolicyBuildResult {
  if (!form.enabled) {
    return { ok: true, payload: null };
  }
  const roleScopeMode: OrchestrationRoleScopeMode =
    form.roleScopeMode === 'ALLOW_LIST' ? 'ALLOW_LIST' : 'ALL_GRANTED';
  const allowedAgentIds = roleScopeMode === 'ALLOW_LIST'
    ? normalizeAgentIds(form.allowedAgentIds)
    : [];
  if (roleScopeMode === 'ALLOW_LIST' && allowedAgentIds.length === 0) {
    return { ok: false, error: '按白名单授权时至少选择一个角色 Agent' };
  }
  const maxConcurrent = Math.trunc(Number(form.maxConcurrentDelegations));
  if (!Number.isFinite(maxConcurrent) || maxConcurrent < MIN_CONCURRENT || maxConcurrent > MAX_CONCURRENT) {
    return { ok: false, error: `并发委派上限须在 ${MIN_CONCURRENT}～${MAX_CONCURRENT} 之间` };
  }
  const maxTotal = Math.trunc(Number(form.maxTotalDelegations));
  if (!Number.isFinite(maxTotal) || maxTotal < MIN_TOTAL || maxTotal > MAX_TOTAL) {
    return { ok: false, error: `累计委派上限须在 ${MIN_TOTAL}～${MAX_TOTAL} 之间` };
  }
  const timeoutSeconds = Math.trunc(Number(form.maxDelegationTimeoutSeconds));
  if (!Number.isFinite(timeoutSeconds)
    || timeoutSeconds < MIN_TIMEOUT_SECONDS
    || timeoutSeconds > MAX_TIMEOUT_SECONDS) {
    return {
      ok: false,
      error: `单次委派超时须在 ${MIN_TIMEOUT_SECONDS}～${MAX_TIMEOUT_SECONDS} 秒之间`,
    };
  }
  const integrationMode: OrchestrationIntegrationMode =
    form.integrationMode === 'MANUAL_REVIEW' ? 'MANUAL_REVIEW' : 'AUTO_INTEGRATE_NO_PUSH';
  return {
    ok: true,
    payload: {
      enabled: true,
      roleScopeMode,
      allowedAgentIds,
      maxConcurrentDelegations: maxConcurrent,
      maxTotalDelegations: maxTotal,
      maxDelegationTimeoutSeconds: timeoutSeconds,
      integrationMode,
    },
  };
}

export function formatOrchestrationSummary(
  policy: OrchestrationPolicyDto | null | undefined,
): string {
  if (!policy || !policy.enabled) return '未开启';
  return policy.integrationMode === 'MANUAL_REVIEW' ? '人工审阅' : '自动合入(不推送)';
}

function normalizeAgentIds(ids: ReadonlyArray<string> | null | undefined): string[] {
  if (!Array.isArray(ids)) return [];
  const seen = new Set<string>();
  const result: string[] = [];
  for (const raw of ids) {
    const trimmed = typeof raw === 'string' ? raw.trim() : '';
    if (!trimmed || seen.has(trimmed)) continue;
    seen.add(trimmed);
    result.push(trimmed);
  }
  return result;
}

function finiteOrDefault(value: unknown, fallback: number): number {
  const numeric = Number(value);
  return Number.isFinite(numeric) ? numeric : fallback;
}
