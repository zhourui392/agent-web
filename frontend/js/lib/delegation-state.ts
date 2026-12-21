/**
 * Pure state reducer, diff aggregator, and action-visibility helpers for
 * dynamic role delegation cards driven by SSE events and REST snapshots.
 *
 * @author zhourui
 * @since 2026-12-19
 */

import type { OrchestrationPlanView } from './orchestration-plan-state.js';

export type DelegationWorkspaceMode = 'READ_ONLY' | 'ISOLATED_WRITE';

export type DelegationStatus =
  | 'PENDING'
  | 'RUNNING'
  | 'SNAPSHOTTING'
  | 'CANCEL_REQUESTED'
  | 'SUCCEEDED'
  | 'FAILED'
  | 'CANCELLED'
  | 'INTERRUPTED';

export type DelegationIntegrationStatus =
  | 'NONE'
  | 'UNMERGED'
  | 'INTEGRATED'
  | 'CONFLICT'
  | 'DISCARDED';

export type DelegationCleanupStatus =
  | 'NONE'
  | 'ACTIVE'
  | 'CLEANED'
  | 'CLEANUP_FAILED';

export type DelegationSseEventType =
  | 'delegation_created'
  | 'delegation_status'
  | 'delegation_delta'
  | 'delegation_result'
  | 'delegation_integrated';

export interface DelegationRepoWorktree {
  repoRelPath: string;
  baseCommit: string;
  worktreePath: string;
  privateRef: string;
  headCommit: string;
  changedFilesCount: number;
  insertions: number;
  deletions: number;
  diffStat: string;
  hasChanges: boolean;
  dirtyBaselineApplied: boolean;
}

export interface DelegationWorktree {
  worktreeRoot: string;
  repos: DelegationRepoWorktree[];
  integrationStatus: DelegationIntegrationStatus;
  cleanupStatus: DelegationCleanupStatus;
}

export interface DelegationAuditEntry {
  toolName: string;
  commandClass: string;
  summary: string;
  status: string;
  exitCode?: number | null;
  durationMs?: number | null;
}

export interface DelegationView {
  delegationId: string;
  agentId: string;
  mentionName: string;
  displayName: string;
  revision: number;
  sequenceNo: number;
  resumedFromId: string | null;
  planStepId?: string | null;
  baseDelegationId?: string | null;
  inspectDelegationId?: string | null;
  workspaceMode: DelegationWorkspaceMode;
  status: DelegationStatus;
  output: string;
  worktree: DelegationWorktree | null;
  integrationStatus: DelegationIntegrationStatus;
  cleanupStatus: DelegationCleanupStatus;
  failureCode: string | null;
  publicError: string | null;
  scopeViolations?: string[];
  executionAudit?: DelegationAuditEntry[];
  extensions?: Record<string, unknown>;
  createdAt?: string | null;
  startedAt?: string | null;
  finishedAt?: string | null;
}

export interface SessionRunDelegationsView {
  runId: string;
  userMessageId: number;
  assistantMessageId: number | null;
  delegations: DelegationView[];
  plan?: OrchestrationPlanView | null;
}

export interface DelegationWorktreeActionView {
  delegationId: string;
  integrationStatus: DelegationIntegrationStatus;
  cleanupStatus: DelegationCleanupStatus;
  conflictFiles: string[];
  message: string;
}

export interface DelegationCardState extends DelegationView {
  runId: string;
  conflictFiles: string[];
  actionMessage: string;
}

export interface WorktreeDiffSummary {
  repoCount: number;
  changedFilesCount: number;
  insertions: number;
  deletions: number;
  hasChanges: boolean;
  dirtyBaselineApplied: boolean;
  shortBranch: string;
  diffStats: Array<{ repoRelPath: string; diffStat: string }>;
}

export interface DelegationCardActions {
  canStop: boolean;
  canIntegrate: boolean;
  canDiscard: boolean;
  canCleanup: boolean;
}

export type TagTone = 'success' | 'danger' | 'info' | 'warning' | 'primary';

const ACTIVE_STATUSES = new Set<string>(['PENDING', 'RUNNING', 'SNAPSHOTTING', 'CANCEL_REQUESTED']);
const TERMINAL_STATUSES = new Set<string>(['SUCCEEDED', 'FAILED', 'CANCELLED', 'INTERRUPTED']);
const PRIVATE_REF_PREFIX = /^refs\/heads\/wt-del\/[^/]+\/|^wt-del\/[^/]+\//;

export function isDelegationActive(status?: string): boolean {
  return ACTIVE_STATUSES.has(status || '');
}

export function isDelegationTerminal(status?: string): boolean {
  return TERMINAL_STATUSES.has(status || '');
}

export function applyDelegationEvent(
  cards: ReadonlyArray<DelegationCardState>,
  runId: string,
  eventType: DelegationSseEventType,
  rawData: string,
): DelegationCardState[] {
  const payload = parseObject(rawData);
  const delegationId = payload ? asString(payload.delegationId) : '';
  if (!payload || !delegationId) {
    return [...cards];
  }
  const existing = cards.find((item) => item.delegationId === delegationId);
  const base = createBaseCard(existing, runId, delegationId, payload);
  let next = base;

  if (eventType === 'delegation_status') {
    next = {
      ...base,
      worktree: payload.worktree !== undefined ? asWorktree(payload.worktree) : base.worktree,
    };
  } else if (eventType === 'delegation_delta') {
    const deltaText = typeof payload.text === 'string' ? payload.text : '';
    next = { ...base, output: base.output + deltaText };
  } else if (eventType === 'delegation_result') {
    next = {
      ...base,
      output: typeof payload.output === 'string' ? payload.output : base.output,
      worktree: payload.worktree !== undefined ? asWorktree(payload.worktree) : base.worktree,
      failureCode: payload.failureCode !== undefined
        ? nullableString(payload.failureCode)
        : base.failureCode,
      publicError: payload.publicError !== undefined
        ? nullableString(payload.publicError)
        : base.publicError,
      scopeViolations: payload.scopeViolations !== undefined
        ? asStringArray(payload.scopeViolations)
        : base.scopeViolations,
      executionAudit: payload.executionAudit !== undefined
        ? asAuditEntries(payload.executionAudit)
        : base.executionAudit,
      extensions: payload.extensions !== undefined
        ? asRecord(payload.extensions)
        : base.extensions,
    };
  } else if (eventType === 'delegation_integrated') {
    const integrationStatus = asIntegrationStatus(payload.integrationStatus, base.integrationStatus);
    const cleanupStatus = payload.cleanupStatus !== undefined
      ? asCleanupStatus(payload.cleanupStatus, base.cleanupStatus)
      : base.cleanupStatus;
    const clearConflicts = integrationStatus === 'INTEGRATED' || integrationStatus === 'DISCARDED';
    const conflictFiles = Array.isArray(payload.conflictFiles)
      ? payload.conflictFiles.filter((value): value is string => typeof value === 'string')
      : (clearConflicts ? [] : base.conflictFiles);
    const message = typeof payload.message === 'string' ? payload.message : base.actionMessage;
    next = {
      ...base,
      integrationStatus,
      cleanupStatus,
      conflictFiles,
      actionMessage: message,
      worktree: syncWorktreeStatuses(base.worktree, integrationStatus, cleanupStatus),
    };
  }

  return upsertSorted(cards, next);
}

export function mergeDelegationSnapshots(
  cards: ReadonlyArray<DelegationCardState>,
  runId: string,
  snapshots: ReadonlyArray<DelegationView>,
): DelegationCardState[] {
  const byId = new Map<string, DelegationCardState>();
  for (const card of cards) {
    byId.set(card.delegationId, card);
  }
  for (const snapshot of snapshots) {
    const prev = byId.get(snapshot.delegationId);
    byId.set(snapshot.delegationId, {
      ...snapshot,
      runId,
      output: snapshot.output ?? prev?.output ?? '',
      scopeViolations: snapshot.scopeViolations ?? prev?.scopeViolations ?? [],
      executionAudit: snapshot.executionAudit ?? prev?.executionAudit ?? [],
      extensions: snapshot.extensions ?? prev?.extensions ?? {},
      conflictFiles: prev?.conflictFiles ?? [],
      actionMessage: prev?.actionMessage ?? '',
    });
  }
  return sortCards(Array.from(byId.values()));
}

export function applyWorktreeActionResult(
  cards: ReadonlyArray<DelegationCardState>,
  result: DelegationWorktreeActionView,
): DelegationCardState[] {
  return cards.map((card) => {
    if (card.delegationId !== result.delegationId) return card;
    const clearConflicts = result.integrationStatus === 'INTEGRATED'
      || result.integrationStatus === 'DISCARDED';
    return {
      ...card,
      integrationStatus: result.integrationStatus,
      cleanupStatus: result.cleanupStatus,
      conflictFiles: clearConflicts ? [] : [...(result.conflictFiles || [])],
      actionMessage: result.message || '',
      worktree: syncWorktreeStatuses(card.worktree, result.integrationStatus, result.cleanupStatus),
    };
  });
}

export function summarizeWorktreeDiff(
  worktree: DelegationWorktree | null | undefined,
): WorktreeDiffSummary | null {
  if (!worktree || !Array.isArray(worktree.repos) || worktree.repos.length === 0) {
    return null;
  }
  let changedFilesCount = 0;
  let insertions = 0;
  let deletions = 0;
  let hasChanges = false;
  let dirtyBaselineApplied = false;
  const diffStats: Array<{ repoRelPath: string; diffStat: string }> = [];

  for (const repo of worktree.repos) {
    changedFilesCount += Number(repo.changedFilesCount) || 0;
    insertions += Number(repo.insertions) || 0;
    deletions += Number(repo.deletions) || 0;
    hasChanges = hasChanges || Boolean(repo.hasChanges);
    dirtyBaselineApplied = dirtyBaselineApplied || Boolean(repo.dirtyBaselineApplied);
    if (repo.diffStat && repo.diffStat.trim()) {
      diffStats.push({ repoRelPath: repo.repoRelPath || '.', diffStat: repo.diffStat });
    }
  }
  const primaryRef = worktree.repos[0]?.privateRef || '';
  return {
    repoCount: worktree.repos.length,
    changedFilesCount,
    insertions,
    deletions,
    hasChanges,
    dirtyBaselineApplied,
    shortBranch: primaryRef.replace(PRIVATE_REF_PREFIX, ''),
    diffStats,
  };
}

export function delegationCardActions(card: DelegationCardState): DelegationCardActions {
  const canStop = isDelegationActive(card.status);
  const hasActiveWrite = card.workspaceMode === 'ISOLATED_WRITE'
    && card.worktree != null
    && card.cleanupStatus === 'ACTIVE';
  const terminal = isDelegationTerminal(card.status);
  const needsDecision = card.integrationStatus === 'UNMERGED'
    || card.integrationStatus === 'CONFLICT';
  return {
    canStop,
    canIntegrate: card.status === 'SUCCEEDED' && hasActiveWrite && needsDecision,
    canDiscard: terminal && hasActiveWrite && needsDecision,
    canCleanup: terminal && hasActiveWrite && card.integrationStatus === 'INTEGRATED',
  };
}

export function delegationStatusMeta(status?: string): { label: string; type: TagTone } {
  switch (status) {
    case 'PENDING': return { label: '排队中', type: 'info' };
    case 'RUNNING': return { label: '运行中', type: 'warning' };
    case 'SNAPSHOTTING': return { label: '快照中', type: 'primary' };
    case 'CANCEL_REQUESTED': return { label: '停止中', type: 'warning' };
    case 'SUCCEEDED': return { label: '已完成', type: 'success' };
    case 'FAILED': return { label: '失败', type: 'danger' };
    case 'CANCELLED': return { label: '已取消', type: 'info' };
    case 'INTERRUPTED': return { label: '已中断', type: 'danger' };
    default: return { label: status || '未知', type: 'info' };
  }
}

export function integrationStatusMeta(
  integrationStatus?: string,
  cleanupStatus?: string,
): { label: string; type: TagTone } | null {
  if (cleanupStatus === 'CLEANUP_FAILED') {
    return { label: '清理失败', type: 'danger' };
  }
  switch (integrationStatus) {
    case 'UNMERGED': return { label: '待合入', type: 'warning' };
    case 'INTEGRATED':
      return cleanupStatus === 'CLEANED'
        ? { label: '已合入 · 已清理', type: 'success' }
        : { label: '已合入', type: 'success' };
    case 'CONFLICT': return { label: '有冲突', type: 'danger' };
    case 'DISCARDED': return { label: '已丢弃', type: 'info' };
    default: return null;
  }
}

export function workspaceAccessLabel(access?: string): string {
  switch (access) {
    case 'READ_ONLY': return '只读';
    case 'ISOLATED_WRITE': return '隔离写';
    default: return '兼容';
  }
}

function createBaseCard(
  existing: DelegationCardState | undefined,
  runId: string,
  delegationId: string,
  payload: Record<string, unknown>,
): DelegationCardState {
  const shortId = delegationId.slice(0, 8);
  return {
    runId: existing?.runId || runId,
    delegationId,
    agentId: asString(payload.agentId) || existing?.agentId || '',
    mentionName: asString(payload.mentionName) || existing?.mentionName || shortId,
    displayName: asString(payload.displayName) || existing?.displayName || shortId,
    revision: typeof payload.revision === 'number' ? payload.revision : (existing?.revision ?? 1),
    sequenceNo: typeof payload.sequenceNo === 'number'
      ? payload.sequenceNo
      : (existing?.sequenceNo ?? Number.MAX_SAFE_INTEGER),
    resumedFromId: payload.resumedFromId !== undefined
      ? nullableString(payload.resumedFromId)
      : (existing?.resumedFromId ?? null),
    planStepId: payload.planStepId !== undefined
      ? nullableString(payload.planStepId)
      : (existing?.planStepId ?? null),
    baseDelegationId: payload.baseDelegationId !== undefined
      ? nullableString(payload.baseDelegationId)
      : (existing?.baseDelegationId ?? null),
    inspectDelegationId: payload.inspectDelegationId !== undefined
      ? nullableString(payload.inspectDelegationId)
      : (existing?.inspectDelegationId ?? null),
    workspaceMode: payload.workspaceMode === 'ISOLATED_WRITE'
      ? 'ISOLATED_WRITE'
      : (payload.workspaceMode === 'READ_ONLY' ? 'READ_ONLY' : (existing?.workspaceMode ?? 'READ_ONLY')),
    status: asStatus(payload.status, existing?.status ?? 'PENDING'),
    output: existing?.output ?? '',
    worktree: existing?.worktree ?? null,
    integrationStatus: asIntegrationStatus(payload.integrationStatus, existing?.integrationStatus ?? 'NONE'),
    cleanupStatus: asCleanupStatus(payload.cleanupStatus, existing?.cleanupStatus ?? 'NONE'),
    failureCode: existing?.failureCode ?? null,
    publicError: existing?.publicError ?? null,
    scopeViolations: existing?.scopeViolations ?? [],
    executionAudit: existing?.executionAudit ?? [],
    extensions: existing?.extensions ?? {},
    createdAt: existing?.createdAt ?? null,
    startedAt: existing?.startedAt ?? null,
    finishedAt: existing?.finishedAt ?? null,
    conflictFiles: existing?.conflictFiles ?? [],
    actionMessage: existing?.actionMessage ?? '',
  };
}

function syncWorktreeStatuses(
  worktree: DelegationWorktree | null,
  integrationStatus: DelegationIntegrationStatus,
  cleanupStatus: DelegationCleanupStatus,
): DelegationWorktree | null {
  if (!worktree) return null;
  return { ...worktree, integrationStatus, cleanupStatus };
}

function upsertSorted(
  cards: ReadonlyArray<DelegationCardState>,
  next: DelegationCardState,
): DelegationCardState[] {
  const index = cards.findIndex((item) => item.delegationId === next.delegationId);
  const copy = [...cards];
  if (index >= 0) copy[index] = next;
  else copy.push(next);
  return sortCards(copy);
}

function sortCards(cards: DelegationCardState[]): DelegationCardState[] {
  return cards.sort((left, right) => {
    if (left.sequenceNo !== right.sequenceNo) {
      return left.sequenceNo - right.sequenceNo;
    }
    return left.delegationId.localeCompare(right.delegationId);
  });
}

function parseObject(rawData: string): Record<string, unknown> | null {
  try {
    const parsed = JSON.parse(rawData || '{}') as unknown;
    return parsed && typeof parsed === 'object' && !Array.isArray(parsed)
      ? parsed as Record<string, unknown>
      : null;
  } catch {
    return null;
  }
}

function asString(value: unknown): string {
  return typeof value === 'string' ? value : '';
}

function nullableString(value: unknown): string | null {
  return typeof value === 'string' ? value : null;
}

function asStatus(value: unknown, fallback: DelegationStatus): DelegationStatus {
  switch (value) {
    case 'PENDING':
    case 'RUNNING':
    case 'SNAPSHOTTING':
    case 'CANCEL_REQUESTED':
    case 'SUCCEEDED':
    case 'FAILED':
    case 'CANCELLED':
    case 'INTERRUPTED':
      return value;
    default:
      return fallback;
  }
}

function asIntegrationStatus(
  value: unknown,
  fallback: DelegationIntegrationStatus,
): DelegationIntegrationStatus {
  switch (value) {
    case 'NONE':
    case 'UNMERGED':
    case 'INTEGRATED':
    case 'CONFLICT':
    case 'DISCARDED':
      return value;
    default:
      return fallback;
  }
}

function asCleanupStatus(
  value: unknown,
  fallback: DelegationCleanupStatus,
): DelegationCleanupStatus {
  switch (value) {
    case 'NONE':
    case 'ACTIVE':
    case 'CLEANED':
    case 'CLEANUP_FAILED':
      return value;
    default:
      return fallback;
  }
}

function asWorktree(value: unknown): DelegationWorktree | null {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return null;
  return value as DelegationWorktree;
}

function asStringArray(value: unknown): string[] {
  if (!Array.isArray(value)) return [];
  return value.filter((item): item is string => typeof item === 'string');
}

function asRecord(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return {};
  return { ...(value as Record<string, unknown>) };
}

function asAuditEntries(value: unknown): DelegationAuditEntry[] {
  if (!Array.isArray(value)) return [];
  return value
    .filter((item): item is Record<string, unknown> =>
      Boolean(item && typeof item === 'object' && !Array.isArray(item)))
    .map((item) => ({
      toolName: asString(item.toolName) || 'tool',
      commandClass: asString(item.commandClass) || 'OTHER',
      summary: asString(item.summary),
      status: asString(item.status) || 'SUCCEEDED',
      exitCode: typeof item.exitCode === 'number' ? item.exitCode : null,
      durationMs: typeof item.durationMs === 'number' ? item.durationMs : null,
    }));
}
