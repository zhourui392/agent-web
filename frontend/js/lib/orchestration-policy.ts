/**
 * Pure orchestration policy form state, normalization, and validation helpers.
 *
 * @author zhourui
 * @since 2026-12-19
 */

export type OrchestrationRoleScopeMode = 'ALL_GRANTED' | 'ALLOW_LIST';
export type OrchestrationIntegrationMode = 'AUTO_INTEGRATE_NO_PUSH' | 'MANUAL_REVIEW';
export type OrchestrationPlanExecutionMode = 'AUTO_EXECUTE' | 'CONFIRM_BEFORE_RUN';

export interface OrchestrationPolicyDto {
  enabled: boolean;
  roleScopeMode: OrchestrationRoleScopeMode;
  allowedAgentIds: string[];
  maxConcurrentDelegations: number;
  maxTotalDelegations: number;
  maxDelegationTimeoutSeconds: number;
  integrationMode: OrchestrationIntegrationMode;
  planExecutionMode?: OrchestrationPlanExecutionMode;
  autoDispatchReadOnlySteps?: boolean;
  requireVerificationBeforeIntegrate?: boolean;
  defaultBlueprintId?: string | null;
  defaultStepMaxAttempts?: number;
}

export interface OrchestrationPolicyFormState {
  enabled: boolean;
  roleScopeMode: OrchestrationRoleScopeMode;
  allowedAgentIds: string[];
  maxConcurrentDelegations: number;
  maxTotalDelegations: number;
  maxDelegationTimeoutSeconds: number;
  integrationMode: OrchestrationIntegrationMode;
  planExecutionMode: OrchestrationPlanExecutionMode;
  autoDispatchReadOnlySteps: boolean;
  requireVerificationBeforeIntegrate: boolean;
  defaultBlueprintId: string;
  defaultStepMaxAttempts: number;
}

export type OrchestrationPolicyBuildResult =
  | { ok: true; payload: OrchestrationPolicyDto | null }
  | { ok: false; error: string };

const MIN_CONCURRENT = 1;
const MAX_CONCURRENT = 6;
const DEFAULT_CONCURRENT = 3;
const MIN_TOTAL = 1;
const MAX_TOTAL = 60;
const DEFAULT_TOTAL = 12;
const MIN_TIMEOUT_SECONDS = 30;
const MAX_TIMEOUT_SECONDS = 7200;
const DEFAULT_TIMEOUT_SECONDS = 900;
const MIN_STEP_ATTEMPTS = 1;
const MAX_STEP_ATTEMPTS = 3;
const BLUEPRINT_ID_PATTERN = /^[a-zA-Z0-9._-]{1,64}$/;

export function defaultOrchestrationPolicyForm(): OrchestrationPolicyFormState {
  return {
    enabled: false,
    roleScopeMode: 'ALL_GRANTED',
    allowedAgentIds: [],
    maxConcurrentDelegations: DEFAULT_CONCURRENT,
    maxTotalDelegations: DEFAULT_TOTAL,
    maxDelegationTimeoutSeconds: DEFAULT_TIMEOUT_SECONDS,
    integrationMode: 'AUTO_INTEGRATE_NO_PUSH',
    planExecutionMode: 'AUTO_EXECUTE',
    autoDispatchReadOnlySteps: false,
    requireVerificationBeforeIntegrate: false,
    defaultBlueprintId: '',
    defaultStepMaxAttempts: MIN_STEP_ATTEMPTS,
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
    planExecutionMode: policy.planExecutionMode === 'CONFIRM_BEFORE_RUN'
      ? 'CONFIRM_BEFORE_RUN'
      : 'AUTO_EXECUTE',
    autoDispatchReadOnlySteps: Boolean(policy.autoDispatchReadOnlySteps),
    requireVerificationBeforeIntegrate: Boolean(policy.requireVerificationBeforeIntegrate),
    defaultBlueprintId: typeof policy.defaultBlueprintId === 'string' ? policy.defaultBlueprintId : '',
    defaultStepMaxAttempts: finiteOrDefault(policy.defaultStepMaxAttempts, MIN_STEP_ATTEMPTS),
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
  const defaultStepMaxAttempts = Math.trunc(Number(form.defaultStepMaxAttempts ?? MIN_STEP_ATTEMPTS));
  if (!Number.isFinite(defaultStepMaxAttempts)
    || defaultStepMaxAttempts < MIN_STEP_ATTEMPTS
    || defaultStepMaxAttempts > MAX_STEP_ATTEMPTS) {
    return {
      ok: false,
      error: `步骤自动重试上限须在 ${MIN_STEP_ATTEMPTS}～${MAX_STEP_ATTEMPTS} 之间`,
    };
  }
  const trimmedBlueprintId = typeof form.defaultBlueprintId === 'string'
    ? form.defaultBlueprintId.trim()
    : '';
  if (trimmedBlueprintId && !BLUEPRINT_ID_PATTERN.test(trimmedBlueprintId)) {
    return { ok: false, error: '默认蓝图 ID 格式不正确（仅允许字母、数字、._-，最长 64 位）' };
  }
  const integrationMode: OrchestrationIntegrationMode =
    form.integrationMode === 'MANUAL_REVIEW' ? 'MANUAL_REVIEW' : 'AUTO_INTEGRATE_NO_PUSH';
  const planExecutionMode: OrchestrationPlanExecutionMode =
    form.planExecutionMode === 'CONFIRM_BEFORE_RUN' ? 'CONFIRM_BEFORE_RUN' : 'AUTO_EXECUTE';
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
      planExecutionMode,
      autoDispatchReadOnlySteps: Boolean(form.autoDispatchReadOnlySteps),
      requireVerificationBeforeIntegrate: Boolean(form.requireVerificationBeforeIntegrate),
      defaultBlueprintId: trimmedBlueprintId || null,
      defaultStepMaxAttempts,
    },
  };
}

export function formatOrchestrationSummary(
  policy: OrchestrationPolicyDto | null | undefined,
): string {
  if (!policy || !policy.enabled) return '未开启';
  const parts = [policy.integrationMode === 'MANUAL_REVIEW' ? '人工审阅' : '自动合入(不推送)'];
  if (policy.planExecutionMode === 'CONFIRM_BEFORE_RUN') parts.push('需确认计划');
  if (policy.autoDispatchReadOnlySteps) parts.push('自动派发只读步');
  if (policy.requireVerificationBeforeIntegrate) parts.push('合入前需验证');
  if (policy.defaultBlueprintId) parts.push(`蓝图:${policy.defaultBlueprintId}`);
  if ((policy.defaultStepMaxAttempts || 1) > 1) {
    parts.push(`自动重试≤${policy.defaultStepMaxAttempts}次`);
  }
  return parts.join(' · ');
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
