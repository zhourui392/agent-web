/**
 * User-facing API client for dynamic role delegation listing, stopping,
 * and manual worktree integration/cleanup actions.
 *
 * @author zhourui
 * @since 2026-12-19
 */
import { fetchJson, postJson } from './client.js';
import type {
  DelegationView,
  DelegationWorktreeActionView,
  SessionRunDelegationsView,
} from '../lib/delegation-state.js';
import type { OrchestrationPlanView } from '../lib/orchestration-plan-state.js';
import type { ArtifactPreviewView, DelegationDiffView } from '../lib/delegation-diff.js';

export function listRunDelegations(runId: string): Promise<DelegationView[]> {
  return fetchJson<DelegationView[]>(`/api/chat/runs/${encodeURIComponent(runId)}/delegations`);
}

export function listSessionDelegations(sessionId: string): Promise<SessionRunDelegationsView[]> {
  return fetchJson<SessionRunDelegationsView[]>(
    `/api/chat/session/${encodeURIComponent(sessionId)}/delegations`,
  );
}

export function stopRunDelegation(runId: string, delegationId: string): Promise<DelegationView> {
  return postJson<DelegationView>(
    `/api/chat/runs/${encodeURIComponent(runId)}/delegations/${encodeURIComponent(delegationId)}/stop`,
  );
}

export function integrateRunDelegation(
  runId: string,
  delegationId: string,
  strategy?: 'MERGE_NO_FF' | 'SQUASH_COMMIT',
): Promise<DelegationWorktreeActionView> {
  return postJson<DelegationWorktreeActionView>(
    `/api/chat/runs/${encodeURIComponent(runId)}/delegations/${encodeURIComponent(delegationId)}/worktree/integrate`,
    strategy ? { strategy } : undefined,
  );
}

export function cleanupRunDelegationWorktree(
  runId: string,
  delegationId: string,
): Promise<DelegationWorktreeActionView> {
  return postJson<DelegationWorktreeActionView>(
    `/api/chat/runs/${encodeURIComponent(runId)}/delegations/${encodeURIComponent(delegationId)}/worktree/cleanup`,
  );
}

export async function getRunOrchestrationPlan(
  runId: string,
): Promise<OrchestrationPlanView | null> {
  const res = await fetch(`/api/chat/runs/${encodeURIComponent(runId)}/plan`);
  if (res.status === 204 || res.status === 404) {
    return null;
  }
  if (!res.ok) {
    throw new Error(`HTTP ${res.status}`);
  }
  return (await res.json()) as OrchestrationPlanView;
}

export function approveRunOrchestrationPlan(
  runId: string,
  comment?: string,
): Promise<OrchestrationPlanView> {
  return postJson<OrchestrationPlanView>(
    `/api/chat/runs/${encodeURIComponent(runId)}/plan/approve`,
    comment ? { comment } : undefined,
  );
}

export function rejectRunOrchestrationPlan(
  runId: string,
  comment?: string,
): Promise<OrchestrationPlanView> {
  return postJson<OrchestrationPlanView>(
    `/api/chat/runs/${encodeURIComponent(runId)}/plan/reject`,
    comment ? { comment } : undefined,
  );
}

export function approveRunPlanStep(
  runId: string,
  stepId: string,
  comment?: string,
): Promise<OrchestrationPlanView> {
  return postJson<OrchestrationPlanView>(
    `/api/chat/runs/${encodeURIComponent(runId)}/plan/steps/${encodeURIComponent(stepId)}/approve`,
    comment ? { comment } : undefined,
  );
}

export function rejectRunPlanStep(
  runId: string,
  stepId: string,
  comment?: string,
): Promise<OrchestrationPlanView> {
  return postJson<OrchestrationPlanView>(
    `/api/chat/runs/${encodeURIComponent(runId)}/plan/steps/${encodeURIComponent(stepId)}/reject`,
    comment ? { comment } : undefined,
  );
}

export async function getRunDelegationDiff(
  runId: string,
  delegationId: string,
  opts?: { repoRelPath?: string; filePath?: string },
): Promise<DelegationDiffView | null> {
  const params = new URLSearchParams();
  if (opts?.repoRelPath) params.set('repoRelPath', opts.repoRelPath);
  if (opts?.filePath) params.set('filePath', opts.filePath);
  const qs = params.toString();
  const url = `/api/chat/runs/${encodeURIComponent(runId)}/delegations/${encodeURIComponent(delegationId)}/diff`
    + (qs ? `?${qs}` : '');
  const res = await fetch(url);
  if (res.status === 204 || res.status === 404) {
    return null;
  }
  if (!res.ok) {
    throw new Error(`HTTP ${res.status}`);
  }
  return (await res.json()) as DelegationDiffView;
}

export function previewRunArtifact(
  runId: string,
  path: string,
  delegationId?: string,
): Promise<ArtifactPreviewView> {
  const params = new URLSearchParams({ path });
  if (delegationId) params.set('delegationId', delegationId);
  return fetchJson<ArtifactPreviewView>(
    `/api/chat/runs/${encodeURIComponent(runId)}/artifacts/preview?${params.toString()}`,
  );
}

export function retryRunPlanStep(
  runId: string,
  stepId: string,
): Promise<Record<string, unknown>> {
  return postJson<Record<string, unknown>>(
    `/api/chat/runs/${encodeURIComponent(runId)}/plan/steps/${encodeURIComponent(stepId)}/retry`,
  );
}

export interface PlanResumeView {
  sourceRunId: string;
  resumedRunId: string;
  sessionId: string;
  status: string;
  completedStepCount: number;
  remainingStepCount: number;
  skippedCompletedStepIds: string[];
  remainingStepIds: string[];
  duplicate: boolean;
}

export function resumeRunOrchestrationPlan(
  runId: string,
  opts?: { comment?: string; idempotencyKey?: string },
): Promise<PlanResumeView> {
  return postJson<PlanResumeView>(
    `/api/chat/runs/${encodeURIComponent(runId)}/plan/resume`,
    opts && (opts.comment || opts.idempotencyKey) ? opts : undefined,
  );
}
