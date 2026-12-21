/**
 * Pure state types, SSE parser, stage grouper, and approval helpers for
 * master-agent orchestration plans.
 *
 * @author zhourui
 * @since 2026-12-20
 */

import type { DelegationCardState, DelegationStatus, TagTone } from './delegation-state.js';

export type PlanExecutionMode = 'AUTO_EXECUTE' | 'CONFIRM_BEFORE_RUN';

export type PlanStepType = 'TASK' | 'APPROVAL_GATE';

export type PlanStepCheckpointStatus =
  | 'NOT_REQUESTED'
  | 'PENDING_APPROVAL'
  | 'APPROVED'
  | 'REJECTED';

export interface PlanStepCheckpoint {
  stepId: string;
  status: PlanStepCheckpointStatus;
  round?: number;
  summary: string;
  artifacts: string[];
  decisionComment: string | null;
  requestedAt?: string | null;
  decidedAt?: string | null;
}

export type PlanApprovalStatus =
  | 'NOT_REQUIRED'
  | 'PENDING_APPROVAL'
  | 'APPROVED'
  | 'REJECTED';

export interface OrchestrationPlanStep {
  stepId: string;
  title: string;
  description: string;
  roleMention: string;
  stepType?: PlanStepType;
  dependsOn: string[];
  fileScope: string[];
  deniedPaths?: string[];
  metadata?: Record<string, unknown>;
  stageIndex: number;
}

export interface OrchestrationPlanView {
  parentRunId: string;
  revision: number;
  summary: string;
  approvalMode: PlanExecutionMode;
  approvalStatus: PlanApprovalStatus;
  approvalComment: string | null;
  steps: OrchestrationPlanStep[];
  stepCheckpoints?: Record<string, PlanStepCheckpoint>;
  createdAt?: string | null;
  updatedAt?: string | null;
  decidedAt?: string | null;
}

export interface PlanStepRuntimeState {
  step: OrchestrationPlanStep;
  status: DelegationStatus | 'WAITING' | PlanStepCheckpointStatus;
  statusLabel: string;
  statusTone: TagTone;
  delegationId: string | null;
  sequenceNo: number | null;
  attemptCount: number;
  durationLabel: string | null;
  canRetry: boolean;
  blockedBy: string[];
  checkpoint: PlanStepCheckpoint | null;
  canDecideCheckpoint: boolean;
}

export interface PlanStageGroup {
  stageIndex: number;
  mode: 'PARALLEL' | 'SERIAL';
  steps: PlanStepRuntimeState[];
}

export interface PlanProgressSummary {
  total: number;
  completed: number;
  active: number;
  failed: number;
}

export function parseOrchestrationPlanEvent(rawData: string): OrchestrationPlanView | null {
  try {
    const parsed = JSON.parse(rawData || '{}') as Partial<OrchestrationPlanView>;
    if (!parsed || typeof parsed !== 'object' || !parsed.parentRunId || !Array.isArray(parsed.steps)) {
      return null;
    }
    return {
      parentRunId: String(parsed.parentRunId),
      revision: Number(parsed.revision) || 1,
      summary: typeof parsed.summary === 'string' ? parsed.summary : '',
      approvalMode: parsed.approvalMode === 'CONFIRM_BEFORE_RUN'
        ? 'CONFIRM_BEFORE_RUN'
        : 'AUTO_EXECUTE',
      approvalStatus: normalizeApprovalStatus(parsed.approvalStatus),
      approvalComment: typeof parsed.approvalComment === 'string' ? parsed.approvalComment : null,
      steps: parsed.steps
        .filter((item): item is OrchestrationPlanStep =>
          Boolean(item && typeof item.stepId === 'string' && typeof item.title === 'string'))
        .map(normalizeStep),
      stepCheckpoints: normalizeCheckpoints(parsed.stepCheckpoints),
      createdAt: typeof parsed.createdAt === 'string' ? parsed.createdAt : null,
      updatedAt: typeof parsed.updatedAt === 'string' ? parsed.updatedAt : null,
      decidedAt: typeof parsed.decidedAt === 'string' ? parsed.decidedAt : null,
    };
  } catch {
    return null;
  }
}

export function canDecidePlan(plan: OrchestrationPlanView | null | undefined): boolean {
  return Boolean(
    plan
    && plan.approvalMode === 'CONFIRM_BEFORE_RUN'
    && plan.approvalStatus === 'PENDING_APPROVAL',
  );
}

export function canResumePlan(
  plan: OrchestrationPlanView | null | undefined,
  stages: ReadonlyArray<PlanStageGroup>,
  isRunActive = false,
): boolean {
  if (!plan || isRunActive || plan.approvalStatus === 'PENDING_APPROVAL') {
    return false;
  }
  const progress = summarizePlanProgress(stages);
  return progress.total > 0 && progress.completed < progress.total;
}

export function planApprovalMeta(status?: string): { label: string; type: TagTone } {
  switch (status) {
    case 'PENDING_APPROVAL': return { label: '待确认', type: 'warning' };
    case 'APPROVED': return { label: '已确认', type: 'success' };
    case 'REJECTED': return { label: '已驳回', type: 'danger' };
    default: return { label: '自动执行', type: 'info' };
  }
}

export function groupPlanStages(
  plan: OrchestrationPlanView | null | undefined,
  delegations: ReadonlyArray<DelegationCardState>,
): PlanStageGroup[] {
  if (!plan || !Array.isArray(plan.steps) || plan.steps.length === 0) {
    return [];
  }
  const byStep = new Map<string, DelegationCardState[]>();
  for (const card of delegations) {
    if (!card.planStepId) continue;
    const list = byStep.get(card.planStepId) || [];
    list.push(card);
    byStep.set(card.planStepId, list);
  }
  const buckets = new Map<number, PlanStepRuntimeState[]>();
  for (const step of plan.steps) {
    const matches = (byStep.get(step.stepId) || [])
      .slice()
      .sort((a, b) => a.sequenceNo - b.sequenceNo);
    const latest = matches.length > 0 ? matches[matches.length - 1] : null;
    const checkpoint = plan.stepCheckpoints?.[step.stepId] || null;
    const runtime = step.stepType === 'APPROVAL_GATE'
      ? toGateRuntime(step, checkpoint)
      : toStepRuntime(step, latest, matches.length);
    const stage = Math.max(1, Number(step.stageIndex) || 1);
    const list = buckets.get(stage) || [];
    list.push(runtime);
    buckets.set(stage, list);
  }
  populateBlockedBy(buckets);
  return Array.from(buckets.entries())
    .sort(([a], [b]) => a - b)
    .map(([stageIndex, steps]) => ({
      stageIndex,
      mode: steps.length > 1 ? 'PARALLEL' : 'SERIAL',
      steps,
    }));
}

export function formatDurationMs(ms: number): string {
  if (!Number.isFinite(ms) || ms < 0) return '';
  if (ms < 1000) return `${Math.round(ms)}ms`;
  const totalSeconds = Math.round(ms / 1000);
  if (totalSeconds < 60) return `${totalSeconds}s`;
  const minutes = Math.floor(totalSeconds / 60);
  const seconds = totalSeconds % 60;
  return seconds > 0 ? `${minutes}m ${seconds}s` : `${minutes}m`;
}

export function computePlanActionHint(
  plan: OrchestrationPlanView | null | undefined,
  stages: ReadonlyArray<PlanStageGroup>,
): { label: string; type: TagTone } {
  if (!plan) return { label: '无计划', type: 'info' };
  if (plan.approvalStatus === 'PENDING_APPROVAL') return { label: '待确认计划', type: 'warning' };
  if (plan.approvalStatus === 'REJECTED') return { label: '已驳回', type: 'danger' };
  const progress = summarizePlanProgress(stages);
  const hasPendingGate = stages.some((stage) =>
    stage.steps.some((item) => item.step.stepType === 'APPROVAL_GATE' && item.status === 'PENDING_APPROVAL'));
  if (hasPendingGate) return { label: '待放行门禁', type: 'warning' };
  if (progress.failed > 0) return { label: '存在失败步骤', type: 'danger' };
  if (progress.total > 0 && progress.completed === progress.total) return { label: '已完成', type: 'success' };
  if (progress.active > 0) return { label: '执行中', type: 'primary' };
  return { label: '待推进', type: 'info' };
}

export function summarizePlanProgress(
  stages: ReadonlyArray<PlanStageGroup>,
): PlanProgressSummary {
  let total = 0;
  let completed = 0;
  let active = 0;
  let failed = 0;
  for (const stage of stages) {
    for (const item of stage.steps) {
      total += 1;
      if (item.status === 'SUCCEEDED' || item.status === 'APPROVED') completed += 1;
      else if (item.status === 'FAILED' || item.status === 'CANCELLED'
        || item.status === 'INTERRUPTED' || item.status === 'REJECTED') {
        failed += 1;
      } else if (item.status === 'PENDING_APPROVAL') {
        active += 1;
      } else if (item.status !== 'WAITING' && item.status !== 'NOT_REQUESTED') {
        active += 1;
      }
    }
  }
  return { total, completed, active, failed };
}

function toStepRuntime(
  step: OrchestrationPlanStep,
  latest: DelegationCardState | null,
  attemptCount: number,
): PlanStepRuntimeState {
  if (!latest) {
    return {
      step,
      status: 'WAITING',
      statusLabel: '待派发',
      statusTone: 'info',
      delegationId: null,
      sequenceNo: null,
      attemptCount: 0,
      durationLabel: null,
      canRetry: false,
      blockedBy: [],
      checkpoint: null,
      canDecideCheckpoint: false,
    };
  }
  const meta = mapStatusMeta(latest.status);
  const canRetry = latest.status === 'FAILED'
    || latest.status === 'CANCELLED'
    || latest.status === 'INTERRUPTED';
  return {
    step,
    status: latest.status,
    statusLabel: meta.label,
    statusTone: meta.type,
    delegationId: latest.delegationId,
    sequenceNo: latest.sequenceNo,
    attemptCount,
    durationLabel: computeDurationLabel(latest.startedAt, latest.finishedAt),
    canRetry,
    blockedBy: [],
    checkpoint: null,
    canDecideCheckpoint: false,
  };
}

function toGateRuntime(
  step: OrchestrationPlanStep,
  checkpoint: PlanStepCheckpoint | null,
): PlanStepRuntimeState {
  const status: PlanStepCheckpointStatus | 'WAITING' = checkpoint?.status || 'WAITING';
  let statusLabel = '待触发门禁';
  let statusTone: TagTone = 'info';
  if (status === 'PENDING_APPROVAL') {
    statusLabel = '待放行';
    statusTone = 'warning';
  } else if (status === 'APPROVED') {
    statusLabel = '已放行';
    statusTone = 'success';
  } else if (status === 'REJECTED') {
    statusLabel = '已驳回返工';
    statusTone = 'danger';
  }
  return {
    step,
    status,
    statusLabel,
    statusTone,
    delegationId: null,
    sequenceNo: null,
    attemptCount: checkpoint?.round || 0,
    durationLabel: null,
    canRetry: false,
    blockedBy: [],
    checkpoint,
    canDecideCheckpoint: status === 'PENDING_APPROVAL',
  };
}

function populateBlockedBy(buckets: Map<number, PlanStepRuntimeState[]>): void {
  const completedIds = new Set<string>();
  const allItems: PlanStepRuntimeState[] = [];
  for (const list of buckets.values()) {
    for (const item of list) {
      allItems.push(item);
      if (item.status === 'SUCCEEDED' || item.status === 'APPROVED') {
        completedIds.add(item.step.stepId);
      }
    }
  }
  for (const item of allItems) {
    if (item.status === 'WAITING' && item.step.dependsOn.length > 0) {
      item.blockedBy = item.step.dependsOn.filter((depId) => !completedIds.has(depId));
    }
  }
}

function computeDurationLabel(startedAt?: string | null, finishedAt?: string | null): string | null {
  if (!startedAt || !finishedAt) return null;
  const startMs = Date.parse(startedAt);
  const endMs = Date.parse(finishedAt);
  if (!Number.isFinite(startMs) || !Number.isFinite(endMs) || endMs < startMs) return null;
  return formatDurationMs(endMs - startMs);
}

function normalizeStep(item: OrchestrationPlanStep): OrchestrationPlanStep {
  return {
    ...item,
    stepType: item.stepType === 'APPROVAL_GATE' ? 'APPROVAL_GATE' : 'TASK',
    dependsOn: Array.isArray(item.dependsOn) ? item.dependsOn : [],
    fileScope: Array.isArray(item.fileScope) ? item.fileScope : [],
    deniedPaths: Array.isArray(item.deniedPaths) ? item.deniedPaths : [],
    metadata: item.metadata && typeof item.metadata === 'object' && !Array.isArray(item.metadata)
      ? { ...(item.metadata as Record<string, unknown>) }
      : {},
  };
}

function normalizeCheckpoints(raw: unknown): Record<string, PlanStepCheckpoint> {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return {};
  const result: Record<string, PlanStepCheckpoint> = {};
  for (const [key, val] of Object.entries(raw as Record<string, unknown>)) {
    if (!val || typeof val !== 'object' || Array.isArray(val)) continue;
    const item = val as Partial<PlanStepCheckpoint>;
    const status = normalizeCheckpointStatus(item.status);
    result[key] = {
      stepId: typeof item.stepId === 'string' ? item.stepId : key,
      status,
      round: typeof item.round === 'number' ? item.round : undefined,
      summary: typeof item.summary === 'string' ? item.summary : '',
      artifacts: Array.isArray(item.artifacts)
        ? item.artifacts.filter((a): a is string => typeof a === 'string')
        : [],
      decisionComment: typeof item.decisionComment === 'string' ? item.decisionComment : null,
      requestedAt: typeof item.requestedAt === 'string' ? item.requestedAt : null,
      decidedAt: typeof item.decidedAt === 'string' ? item.decidedAt : null,
    };
  }
  return result;
}

function normalizeCheckpointStatus(value: unknown): PlanStepCheckpointStatus {
  switch (value) {
    case 'PENDING_APPROVAL':
    case 'APPROVED':
    case 'REJECTED':
    case 'NOT_REQUESTED':
      return value;
    default:
      return 'NOT_REQUESTED';
  }
}

function mapStatusMeta(status: DelegationStatus): { label: string; type: TagTone } {
  switch (status) {
    case 'PENDING': return { label: '排队中', type: 'info' };
    case 'RUNNING': return { label: '运行中', type: 'warning' };
    case 'SNAPSHOTTING': return { label: '快照中', type: 'primary' };
    case 'CANCEL_REQUESTED': return { label: '停止中', type: 'warning' };
    case 'SUCCEEDED': return { label: '已完成', type: 'success' };
    case 'FAILED': return { label: '失败', type: 'danger' };
    case 'CANCELLED': return { label: '已取消', type: 'info' };
    case 'INTERRUPTED': return { label: '已中断', type: 'danger' };
  }
}

function normalizeApprovalStatus(value: unknown): PlanApprovalStatus {
  switch (value) {
    case 'PENDING_APPROVAL':
    case 'APPROVED':
    case 'REJECTED':
    case 'NOT_REQUIRED':
      return value;
    default:
      return 'NOT_REQUIRED';
  }
}
