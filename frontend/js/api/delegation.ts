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
