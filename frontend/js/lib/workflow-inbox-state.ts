/**
 * Pure state types, 4-bucket inbox mapping, stage progress builder,
 * clarification/form validators, DAG grouper, Last-Event-ID cursor tracker,
 * and SSE event reducers for backend state-machine orchestration plans.
 *
 * @author alex
 * @since 2026-12-20
 */

import type { TagTone } from './delegation-state.js';

export type WorkflowExecutionEngine = 'STATE_MACHINE' | 'LEGACY_MCP';

export type WorkflowHitlPolicy = 'TIERED' | 'AUTO' | 'CONSERVATIVE';

export type WorkflowBucket = 'ACTION_REQUIRED' | 'RUNNING' | 'REVIEW' | 'ARCHIVED';

export type WorkflowBucketFilter = 'ALL' | WorkflowBucket;

export type WorkflowState =
  | 'CREATED'
  | 'CLARIFYING'
  | 'WAITING_CLARIFICATION'
  | 'RESEARCHING'
  | 'DESIGNING'
  | 'DESIGN_VERIFYING'
  | 'WAITING_DESIGN_APPROVAL'
  | 'SPLITTING_TASKS'
  | 'PROVISIONING_LANE'
  | 'EXECUTING_UNITS'
  | 'TESTING_VERIFYING'
  | 'REPORTING'
  | 'READY_FOR_REVIEW'
  | 'NEEDS_INTERVENTION'
  | 'COMPLETED'
  | 'CANCELLED'
  | 'FAILED';

export type WorkflowCompletionMode = 'KEEP_BRANCH' | 'MERGE_TO_BASE' | 'REWORK';

export type WorkflowResumeTargetState =
  | 'CLARIFYING'
  | 'DESIGNING'
  | 'EXECUTING_UNITS'
  | 'TESTING_VERIFYING';

export const WORKFLOW_SSE_EVENTS = [
  'workflow_state_changed',
  'workflow_clarification_requested',
  'workflow_design_ready',
  'workflow_lane_provisioned',
  'workflow_unit_updated',
  'workflow_verification_updated',
  'workflow_report_ready',
  'inbox_summary_updated',
] as const;

export type WorkflowSseEventType = (typeof WORKFLOW_SSE_EVENTS)[number];

export interface WorkflowBucketCounts {
  actionRequired: number;
  running: number;
  review: number;
  archived: number;
}

export interface ClarificationQuestion {
  id: string;
  prompt: string;
  required?: boolean;
  options?: string[];
  allowFreeText?: boolean;
}

export interface ClarificationAnswerDraft {
  selectedOption?: string;
  freeText?: string;
}

export interface ClarificationAnswer {
  questionId: string;
  selectedOption?: string;
  freeText?: string;
}

export interface ClarificationState {
  questions: ClarificationQuestion[];
  answers?: ClarificationAnswer[];
  summary?: string;
  requestedAt?: number | null;
  answeredAt?: number | null;
}

export interface StageArtifact {
  stage?: string;
  name?: string;
  path: string;
  sha256?: string;
  summary?: string;
  createdAt?: number;
}

export interface TaskUnitView {
  unitId: string;
  title: string;
  description?: string;
  roleMention?: string;
  dependsOn: string[];
  fileScope: string[];
  deniedPaths?: string[];
  verifyCommands?: string[];
  stageIndex?: number;
  status: string;
  delegationId?: string | null;
  attemptNo?: number;
  summary?: string;
  exitCode?: number | null;
}

export interface LaneRepoWorktreeSummary {
  serviceId: string;
  repoPath: string;
  baseRef?: string;
  branchName: string;
  worktreePath: string;
  allocatedPort?: number | null;
  envFileWritten?: string | null;
}

export interface WorkflowLaneView {
  laneId: string;
  planId: string;
  slot: number;
  vibeTag: string;
  status: string;
  allocatedPorts: Record<string, number>;
  repos?: LaneRepoWorktreeSummary[];
  errorMessage?: string | null;
  createdAt?: number;
  updatedAt?: number;
}

export interface WorkflowMergeResult {
  serviceId?: string;
  repoPath?: string;
  branchName?: string;
  baseBranch?: string;
  merged?: boolean;
  commit?: string;
  conflict?: boolean;
  message?: string;
}

export interface WorkflowPlanSummary {
  id: string;
  title: string;
  workflowState: WorkflowState;
  hitlPolicy: WorkflowHitlPolicy;
  executionEngine: WorkflowExecutionEngine;
  designRequired?: boolean;
  laneId?: string | null;
  vibeTag?: string | null;
  slot?: number | null;
  conflictWarnings?: string[];
  lastErrorSummary?: string | null;
  createdAt: number;
  updatedAt: number;
  ownerUserId?: string;
  sourceSessionId?: string | null;
  parentRunId?: string | null;
  clientRequestId?: string | null;
}

export interface WorkflowPlanDetail extends WorkflowPlanSummary {
  requirementText: string;
  workspaceRoot?: string | null;
  targetServices?: string[];
  version: number;
  clarification?: ClarificationState | null;
  artifacts: StageArtifact[];
  units: TaskUnitView[];
  lane: WorkflowLaneView | null;
  conflictWarnings: string[];
  availableActions: string[];
  retryCounts?: { logicRetries?: Record<string, number>; envRetries?: Record<string, number> } | Record<string, number>;
  lastErrorCode?: string | null;
  lastEventSeq: number;
  verificationSummaries?: VerificationSummary[];
  mergeResults?: WorkflowMergeResult[];
}

export interface VerificationSummary {
  tier?: string;
  exitCode?: number | null;
  summary?: string;
  timestamp?: number;
}

export interface WorkflowPlanListResponse {
  counts: WorkflowBucketCounts;
  items: WorkflowPlanSummary[];
}

export interface WorkflowCreateRequest {
  title: string;
  requirementText: string;
  workspaceRoot?: string;
  targetServices?: string[];
  hitlPolicy?: WorkflowHitlPolicy;
  forceDesign?: boolean;
  sourceSessionId?: string | null;
  clientRequestId?: string | null;
}

export interface WorkflowCreateResponse {
  id: string;
  title: string;
  workflowState: WorkflowState;
  hitlPolicy: WorkflowHitlPolicy;
  executionEngine: WorkflowExecutionEngine;
  createdAt: number;
}

export interface WorkflowTransitionResponse {
  id: string;
  workflowState: WorkflowState;
  version: number;
}

export interface WorkflowCompleteResponse {
  id: string;
  workflowState: WorkflowState;
  mergeResults?: WorkflowMergeResult[] | null;
}

export interface WorkflowSseEnvelope {
  eventType: WorkflowSseEventType;
  planId: string;
  seq: number;
  workflowState: WorkflowState | null;
  timestamp: number;
  detail: Record<string, unknown>;
}

export interface WorkflowInboxState {
  counts: WorkflowBucketCounts;
  items: WorkflowPlanSummary[];
}

export type StageNodeStatus =
  | 'completed'
  | 'active'
  | 'waiting'
  | 'pending'
  | 'skipped'
  | 'intervention'
  | 'cancelled';

export interface StageProgressStep {
  key: 'clarify' | 'research' | 'design' | 'split' | 'lane' | 'code' | 'verify' | 'report';
  label: string;
  status: StageNodeStatus;
}

export interface StageProgressResult {
  steps: StageProgressStep[];
  currentStageKey: StageProgressStep['key'] | null;
  percent: number;
  headline: string;
}

export interface TaskUnitStageItem {
  unit: TaskUnitView;
  blockedBy: string[];
  tone: TagTone;
  statusLabel: string;
}

export interface TaskUnitStageGroup {
  stageIndex: number;
  mode: 'PARALLEL' | 'SERIAL';
  units: TaskUnitStageItem[];
}

export interface CursorTracker {
  readonly lastSeq: number;
  shouldApply(eventId: string | number | null | undefined): boolean;
  advance(eventId: string | number | null | undefined): number;
  reset(seq?: number): void;
}

export interface InboxCursorTracker {
  getLastSeq(planId: string): number;
  shouldApply(planId: string, seq: number): boolean;
  advance(planId: string, seq: number): number;
  reset(): void;
}

export interface WorkflowLinkCandidate {
  id?: string | null;
  workflowPlanId?: string | null;
  parentRunId?: string | null;
  executionEngine?: string | null;
  workflowState?: string | null;
}

const ACTION_REQUIRED_STATES = new Set<WorkflowState>([
  'WAITING_CLARIFICATION',
  'WAITING_DESIGN_APPROVAL',
  'NEEDS_INTERVENTION',
]);

const REVIEW_STATES = new Set<WorkflowState>(['READY_FOR_REVIEW']);

const ARCHIVED_STATES = new Set<WorkflowState>(['COMPLETED', 'CANCELLED', 'FAILED']);

const STAGE_ORDER: Array<{ key: StageProgressStep['key']; label: string }> = [
  { key: 'clarify', label: '澄清' },
  { key: 'research', label: '调研' },
  { key: 'design', label: '方案' },
  { key: 'split', label: '拆解' },
  { key: 'lane', label: 'Lane' },
  { key: 'code', label: '编码' },
  { key: 'verify', label: '验证' },
  { key: 'report', label: '汇报' },
];

export function classifyWorkflowBucket(state: WorkflowState | string | null | undefined): WorkflowBucket {
  const normalized = String(state || '').toUpperCase() as WorkflowState;
  if (ACTION_REQUIRED_STATES.has(normalized)) return 'ACTION_REQUIRED';
  if (REVIEW_STATES.has(normalized)) return 'REVIEW';
  if (ARCHIVED_STATES.has(normalized)) return 'ARCHIVED';
  return 'RUNNING';
}

export function computeBucketCounts(items: ReadonlyArray<Pick<WorkflowPlanSummary, 'workflowState'>>): WorkflowBucketCounts {
  const counts: WorkflowBucketCounts = {
    actionRequired: 0,
    running: 0,
    review: 0,
    archived: 0,
  };
  for (const item of items) {
    const bucket = classifyWorkflowBucket(item.workflowState);
    if (bucket === 'ACTION_REQUIRED') counts.actionRequired += 1;
    else if (bucket === 'RUNNING') counts.running += 1;
    else if (bucket === 'REVIEW') counts.review += 1;
    else counts.archived += 1;
  }
  return counts;
}

export function computeInboxBadgeCount(counts: Partial<WorkflowBucketCounts> | null | undefined): number {
  if (!counts) return 0;
  const action = Number(counts.actionRequired) || 0;
  const review = Number(counts.review) || 0;
  return Math.max(0, action + review);
}

export function filterPlansByBucket(
  items: ReadonlyArray<WorkflowPlanSummary>,
  bucket: WorkflowBucketFilter,
): WorkflowPlanSummary[] {
  const filtered = bucket === 'ALL'
    ? items.slice()
    : items.filter((item) => classifyWorkflowBucket(item.workflowState) === bucket);
  return filtered.sort((a, b) => (Number(b.updatedAt) || 0) - (Number(a.updatedAt) || 0));
}

export function workflowStateMeta(state: WorkflowState | string | null | undefined): {
  label: string;
  tone: TagTone;
  bucket: WorkflowBucket;
} {
  const key = String(state || 'CREATED').toUpperCase() as WorkflowState;
  const bucket = classifyWorkflowBucket(key);
  switch (key) {
    case 'CREATED': return { label: '已创建', tone: 'info', bucket };
    case 'CLARIFYING': return { label: '需求分析中', tone: 'primary', bucket };
    case 'WAITING_CLARIFICATION': return { label: '待澄清答复', tone: 'warning', bucket };
    case 'RESEARCHING': return { label: '只读调研中', tone: 'primary', bucket };
    case 'DESIGNING': return { label: '方案设计中', tone: 'primary', bucket };
    case 'DESIGN_VERIFYING': return { label: '方案验证中', tone: 'primary', bucket };
    case 'WAITING_DESIGN_APPROVAL': return { label: '待审批方案', tone: 'warning', bucket };
    case 'SPLITTING_TASKS': return { label: '拆分任务中', tone: 'primary', bucket };
    case 'PROVISIONING_LANE': return { label: '初始化 Lane', tone: 'primary', bucket };
    case 'EXECUTING_UNITS': return { label: '编码执行中', tone: 'primary', bucket };
    case 'TESTING_VERIFYING': return { label: '分层验证中', tone: 'primary', bucket };
    case 'REPORTING': return { label: '生成报告中', tone: 'primary', bucket };
    case 'READY_FOR_REVIEW': return { label: '待验收', tone: 'success', bucket };
    case 'NEEDS_INTERVENTION': return { label: '需人工介入', tone: 'danger', bucket };
    case 'COMPLETED': return { label: '已完成', tone: 'success', bucket };
    case 'CANCELLED': return { label: '已取消', tone: 'info', bucket };
    case 'FAILED': return { label: '已失败', tone: 'danger', bucket };
    default: return { label: key, tone: 'info', bucket };
  }
}

export function hitlPolicyLabel(policy?: WorkflowHitlPolicy | string | null): string {
  switch (policy) {
    case 'AUTO': return '自动推进';
    case 'CONSERVATIVE': return '保守确认';
    case 'TIERED':
    default:
      return '分级介入';
  }
}

function resolveStagePointer(state: WorkflowState): {
  index: number;
  mode: StageNodeStatus;
} {
  switch (state) {
    case 'CREATED':
    case 'CLARIFYING': return { index: 0, mode: 'active' };
    case 'WAITING_CLARIFICATION': return { index: 0, mode: 'waiting' };
    case 'RESEARCHING': return { index: 1, mode: 'active' };
    case 'DESIGNING':
    case 'DESIGN_VERIFYING': return { index: 2, mode: 'active' };
    case 'WAITING_DESIGN_APPROVAL': return { index: 2, mode: 'waiting' };
    case 'SPLITTING_TASKS': return { index: 3, mode: 'active' };
    case 'PROVISIONING_LANE': return { index: 4, mode: 'active' };
    case 'EXECUTING_UNITS': return { index: 5, mode: 'active' };
    case 'TESTING_VERIFYING': return { index: 6, mode: 'active' };
    case 'REPORTING': return { index: 7, mode: 'active' };
    case 'READY_FOR_REVIEW': return { index: 7, mode: 'waiting' };
    case 'COMPLETED': return { index: 8, mode: 'completed' };
    case 'NEEDS_INTERVENTION': return { index: 5, mode: 'intervention' };
    case 'CANCELLED':
    case 'FAILED': return { index: 0, mode: 'cancelled' };
    default: return { index: 0, mode: 'active' };
  }
}

export function buildStageProgress(
  state: WorkflowState,
  designRequired = true,
  lastStageHint?: WorkflowState | null,
): StageProgressResult {
  const effectiveState = state === 'NEEDS_INTERVENTION' && lastStageHint
    ? lastStageHint
    : state;
  const pointer = resolveStagePointer(effectiveState);
  const isIntervention = state === 'NEEDS_INTERVENTION';
  const isTerminalCancel = state === 'CANCELLED' || state === 'FAILED';
  const isCompleted = state === 'COMPLETED';
  const meta = workflowStateMeta(state);

  const steps: StageProgressStep[] = STAGE_ORDER.map((item, idx) => {
    if (isCompleted) {
      return {
        key: item.key,
        label: item.label,
        status: item.key === 'design' && !designRequired ? 'skipped' : 'completed',
      };
    }
    if (item.key === 'design' && !designRequired && pointer.index > 1) {
      return { key: item.key, label: item.label, status: 'skipped' };
    }
    if (isTerminalCancel) {
      return {
        key: item.key,
        label: item.label,
        status: idx === 0 ? 'cancelled' : 'pending',
      };
    }
    if (idx < pointer.index) {
      return { key: item.key, label: item.label, status: 'completed' };
    }
    if (idx === pointer.index) {
      return {
        key: item.key,
        label: item.label,
        status: isIntervention ? 'intervention' : pointer.mode,
      };
    }
    return { key: item.key, label: item.label, status: 'pending' };
  });

  const activeCount = steps.filter((s) => s.status === 'completed' || s.status === 'skipped').length;
  const percent = isCompleted
    ? 100
    : Math.min(95, Math.round((activeCount / STAGE_ORDER.length) * 100));
  const currentStep = pointer.index < STAGE_ORDER.length ? STAGE_ORDER[pointer.index].key : null;

  return {
    steps,
    currentStageKey: isCompleted ? 'report' : currentStep,
    percent,
    headline: meta.label,
  };
}

export function normalizeClarificationQuestions(raw: unknown): ClarificationQuestion[] {
  if (!Array.isArray(raw)) return [];
  const result: ClarificationQuestion[] = [];
  for (let idx = 0; idx < raw.length; idx += 1) {
    const entry = raw[idx];
    if (!entry || typeof entry !== 'object') continue;
    const item = entry as Record<string, unknown>;
    const rawId = item.id ?? item.questionId;
    const id = typeof rawId === 'string' && rawId.trim() ? rawId.trim() : `q-${idx + 1}`;
    const prompt = typeof item.prompt === 'string' ? item.prompt : '';
    const options = Array.isArray(item.options) ? item.options.map(String) : undefined;
    const required = typeof item.required === 'boolean' ? item.required : undefined;
    const allowFreeText = typeof item.allowFreeText === 'boolean' ? item.allowFreeText : undefined;
    result.push({ id, prompt, options, required, allowFreeText });
  }
  return result;
}

export function validateClarificationAnswers(
  questions: ReadonlyArray<ClarificationQuestion>,
  drafts: Record<string, ClarificationAnswerDraft | undefined>,
): { valid: boolean; errors: Record<string, string>; payload: ClarificationAnswer[] } {
  const errors: Record<string, string> = {};
  const payload: ClarificationAnswer[] = [];

  for (const question of questions) {
    const draft = drafts[question.id];
    const selectedOption = (draft?.selectedOption || '').trim();
    const freeText = (draft?.freeText || '').trim();
    const isRequired = question.required !== false;

    if (!selectedOption && !freeText) {
      if (isRequired) {
        errors[question.id] = '请先选择选项或填写补充说明';
      }
      continue;
    }

    const answer: ClarificationAnswer = { questionId: question.id };
    if (selectedOption) answer.selectedOption = selectedOption;
    if (freeText) answer.freeText = freeText;
    payload.push(answer);
  }

  return {
    valid: Object.keys(errors).length === 0,
    errors,
    payload,
  };
}

export function validateCreatePlanForm(form: {
  title?: string;
  requirementText?: string;
  workspaceRoot?: string;
}): { valid: boolean; errors: Record<string, string> } {
  const errors: Record<string, string> = {};
  const title = (form.title || '').trim();
  const requirementText = (form.requirementText || '').trim();
  if (!title) errors.title = '请输入任务标题';
  else if (title.length > 120) errors.title = '任务标题不能超过 120 字符';

  if (!requirementText) errors.requirementText = '请输入需求描述';
  else if (requirementText.length > 8000) errors.requirementText = '需求描述不能超过 8000 字符';

  return { valid: Object.keys(errors).length === 0, errors };
}

export function validateDesignDecision(
  action: 'approve' | 'reject',
  comment: string,
): { valid: boolean; error: string } {
  const trimmed = (comment || '').trim();
  if (action === 'reject' && !trimmed) {
    return { valid: false, error: '驳回方案时请填写原因或修改意见' };
  }
  if (trimmed.length > 1000) {
    return { valid: false, error: '备注不能超过 1000 字符' };
  }
  return { valid: true, error: '' };
}

function unitStatusMeta(status: string): { label: string; tone: TagTone } {
  switch (String(status || '').toUpperCase()) {
    case 'SUCCEEDED':
    case 'COMPLETED':
    case 'MERGED': return { label: '已完成', tone: 'success' };
    case 'RUNNING':
    case 'EXECUTING':
    case 'REVIEWING': return { label: '执行中', tone: 'warning' };
    case 'FAILED':
    case 'VIOLATION':
    case 'CONFLICT': return { label: '失败', tone: 'danger' };
    case 'CANCELLED': return { label: '已取消', tone: 'info' };
    case 'PENDING':
    case 'READY':
    default: return { label: '待执行', tone: 'info' };
  }
}

function computeUnitStageMap(units: ReadonlyArray<TaskUnitView>): Map<string, number> {
  const byId = new Map<string, TaskUnitView>();
  for (const unit of units) byId.set(unit.unitId, unit);

  const memo = new Map<string, number>();
  const visiting = new Set<string>();

  function depth(unitId: string): number {
    const cached = memo.get(unitId);
    if (cached != null) return cached;
    const unit = byId.get(unitId);
    if (!unit) return 1;
    if (typeof unit.stageIndex === 'number' && Number.isFinite(unit.stageIndex) && unit.stageIndex >= 1) {
      const value = Math.floor(unit.stageIndex);
      memo.set(unitId, value);
      return value;
    }
    if (visiting.has(unitId)) return 1;
    visiting.add(unitId);
    let maxParent = 0;
    for (const depId of unit.dependsOn || []) {
      maxParent = Math.max(maxParent, depth(depId));
    }
    visiting.delete(unitId);
    const result = maxParent + 1;
    memo.set(unitId, result);
    return result;
  }

  for (const unit of units) depth(unit.unitId);
  return memo;
}

export function groupTaskUnitsByStage(units: ReadonlyArray<TaskUnitView>): TaskUnitStageGroup[] {
  if (!Array.isArray(units) || units.length === 0) return [];
  const stageMap = computeUnitStageMap(units);
  const completedIds = new Set(
    units
      .filter((u) => ['SUCCEEDED', 'COMPLETED', 'MERGED'].includes(String(u.status || '').toUpperCase()))
      .map((u) => u.unitId),
  );

  const buckets = new Map<number, TaskUnitStageItem[]>();
  for (const unit of units) {
    const stageIndex = stageMap.get(unit.unitId) || 1;
    const meta = unitStatusMeta(unit.status);
    const normalized = String(unit.status || '').toUpperCase();
    const blockedBy = (normalized === 'PENDING' || normalized === 'READY')
      ? (unit.dependsOn || []).filter((dep: string) => !completedIds.has(dep))
      : [];
    const list = buckets.get(stageIndex) || [];
    list.push({ unit, blockedBy, tone: meta.tone, statusLabel: meta.label });
    buckets.set(stageIndex, list);
  }

  return Array.from(buckets.entries())
    .sort(([a], [b]) => a - b)
    .map(([stageIndex, items]) => ({
      stageIndex,
      mode: items.length > 1 ? 'PARALLEL' : 'SERIAL',
      units: items,
    }));
}

export function createCursorTracker(initialSeq = 0): CursorTracker {
  let cursor = Math.max(0, Number(initialSeq) || 0);
  const parseNumeric = (eventId: string | number | null | undefined): number | null => {
    if (eventId == null) return null;
    const raw = String(eventId).trim();
    if (!/^\d+$/.test(raw)) return null;
    const n = Number(raw);
    return Number.isSafeInteger(n) ? n : null;
  };
  return {
    get lastSeq() {
      return cursor;
    },
    shouldApply(eventId) {
      const seq = parseNumeric(eventId);
      return seq == null || seq > cursor;
    },
    advance(eventId) {
      const seq = parseNumeric(eventId);
      if (seq != null && seq > cursor) {
        cursor = seq;
      }
      return cursor;
    },
    reset(seq = 0) {
      cursor = Math.max(0, Number(seq) || 0);
    },
  };
}

export function parseWorkflowSseEvent(
  eventType: string,
  rawData: string,
  lastEventId?: string | number | null,
): WorkflowSseEnvelope | null {
  if (!WORKFLOW_SSE_EVENTS.includes(eventType as WorkflowSseEventType)) {
    return null;
  }
  try {
    const parsed = JSON.parse(rawData || '{}') as Record<string, unknown>;
    if (!parsed || typeof parsed !== 'object') return null;
    const seqRaw = parsed.seq ?? lastEventId ?? 0;
    const seq = Number.isFinite(Number(seqRaw)) ? Math.max(0, Number(seqRaw)) : 0;
    const detail = parsed.detail && typeof parsed.detail === 'object' && !Array.isArray(parsed.detail)
      ? { ...(parsed.detail as Record<string, unknown>) }
      : {};
    return {
      eventType: eventType as WorkflowSseEventType,
      planId: typeof parsed.planId === 'string' ? parsed.planId : '',
      seq,
      workflowState: typeof parsed.workflowState === 'string'
        ? (parsed.workflowState as WorkflowState)
        : null,
      timestamp: Number.isFinite(Number(parsed.timestamp)) ? Number(parsed.timestamp) : Date.now(),
      detail,
    };
  } catch {
    return null;
  }
}

export function reduceWorkflowDetailEvent(
  current: WorkflowPlanDetail,
  envelope: WorkflowSseEnvelope,
  tracker?: CursorTracker,
): { detail: WorkflowPlanDetail; applied: boolean; inboxCounts?: WorkflowBucketCounts } {
  if (envelope.planId && envelope.planId !== current.id) {
    return { detail: current, applied: false };
  }
  if (tracker && envelope.seq > 0 && !tracker.shouldApply(envelope.seq)) {
    return { detail: current, applied: false };
  }

  let next: WorkflowPlanDetail = {
    ...current,
    workflowState: envelope.workflowState || current.workflowState,
    lastEventSeq: Math.max(current.lastEventSeq || 0, envelope.seq || 0),
    updatedAt: Math.max(current.updatedAt || 0, envelope.timestamp || 0),
  };
  let inboxCounts: WorkflowBucketCounts | undefined;

  const d = envelope.detail;
  switch (envelope.eventType) {
    case 'workflow_clarification_requested': {
      const questions = normalizeClarificationQuestions(d.questions);
      next = {
        ...next,
        clarification: {
          ...(next.clarification || { questions: [] }),
          questions,
          requestedAt: envelope.timestamp,
        },
      };
      break;
    }
    case 'workflow_design_ready': {
      if (Array.isArray(d.conflictWarnings)) {
        next.conflictWarnings = d.conflictWarnings.map(String);
      }
      if (typeof d.designRequired === 'boolean') {
        next.designRequired = d.designRequired;
      }
      if (typeof d.artifactPath === 'string' && d.artifactPath) {
        next.artifacts = upsertArtifact(next.artifacts, {
          stage: 'DESIGNING',
          name: '设计方案',
          path: d.artifactPath,
          sha256: typeof d.sha256 === 'string' ? d.sha256 : undefined,
          createdAt: envelope.timestamp,
        });
      }
      break;
    }
    case 'workflow_lane_provisioned': {
      if (d.lane && typeof d.lane === 'object') {
        next.lane = d.lane as WorkflowLaneView;
        next.laneId = next.lane.laneId;
      } else if (typeof d.laneId === 'string') {
        next.laneId = d.laneId;
      }
      break;
    }
    case 'workflow_unit_updated': {
      if (typeof d.unitId === 'string' && d.unitId) {
        const updatedUnit: TaskUnitView = {
          unitId: d.unitId,
          title: typeof d.title === 'string' ? d.title : d.unitId,
          dependsOn: Array.isArray(d.dependsOn) ? d.dependsOn.map(String) : [],
          fileScope: Array.isArray(d.fileScope) ? d.fileScope.map(String) : [],
          status: typeof d.status === 'string' ? d.status : 'RUNNING',
          stageIndex: typeof d.stageIndex === 'number' ? d.stageIndex : undefined,
          delegationId: typeof d.delegationId === 'string' ? d.delegationId : undefined,
          exitCode: typeof d.exitCode === 'number' ? d.exitCode : undefined,
          summary: typeof d.summary === 'string' ? d.summary : undefined,
        };
        const idx = next.units.findIndex((u) => u.unitId === updatedUnit.unitId);
        if (idx >= 0) {
          const copy = next.units.slice();
          copy[idx] = { ...copy[idx], ...updatedUnit };
          next.units = copy;
        } else {
          next.units = [...next.units, updatedUnit];
        }
      }
      break;
    }
    case 'workflow_verification_updated': {
      const entry: VerificationSummary = {
        tier: typeof d.tier === 'string' ? d.tier : undefined,
        exitCode: typeof d.exitCode === 'number' ? d.exitCode : null,
        summary: typeof d.summary === 'string' ? d.summary : undefined,
        timestamp: envelope.timestamp,
      };
      next.verificationSummaries = [...(next.verificationSummaries || []), entry];
      break;
    }
    case 'workflow_report_ready': {
      if (typeof d.reportPath === 'string' && d.reportPath) {
        next.artifacts = upsertArtifact(next.artifacts, {
          stage: 'REPORTING',
          name: '验收报告',
          path: d.reportPath,
          sha256: typeof d.sha256 === 'string' ? d.sha256 : undefined,
          summary: typeof d.summary === 'string' ? d.summary : undefined,
          createdAt: envelope.timestamp,
        });
      }
      break;
    }
    case 'inbox_summary_updated': {
      if (isValidBucketCounts(d.counts)) {
        inboxCounts = d.counts;
      }
      break;
    }
    case 'workflow_state_changed':
    default: {
      if (typeof d.errorSummary === 'string') {
        next.lastErrorSummary = d.errorSummary;
      }
      if (typeof d.errorCode === 'string') {
        next.lastErrorCode = d.errorCode;
      }
      if (Array.isArray(d.conflictWarnings)) {
        next.conflictWarnings = d.conflictWarnings.map(String);
      }
      break;
    }
  }

  if (tracker && envelope.seq > 0) {
    tracker.advance(envelope.seq);
  }
  return { detail: next, applied: true, inboxCounts };
}

export function createInboxCursorTracker(): InboxCursorTracker {
  const byPlan = new Map<string, number>();
  return {
    getLastSeq(planId: string) {
      return byPlan.get(planId) ?? 0;
    },
    shouldApply(planId: string, seq: number) {
      if (!planId || !Number.isFinite(seq) || seq <= 0) return true;
      return seq > (byPlan.get(planId) ?? 0);
    },
    advance(planId: string, seq: number) {
      if (!planId || !Number.isFinite(seq) || seq <= 0) return byPlan.get(planId) ?? 0;
      const next = Math.max(byPlan.get(planId) ?? 0, seq);
      byPlan.set(planId, next);
      return next;
    },
    reset() {
      byPlan.clear();
    },
  };
}

export function reduceWorkflowInboxEvent(
  state: WorkflowInboxState,
  envelope: WorkflowSseEnvelope,
  tracker?: InboxCursorTracker,
): WorkflowInboxState {
  if (tracker && envelope.planId && envelope.seq > 0 && !tracker.shouldApply(envelope.planId, envelope.seq)) {
    return state;
  }

  let nextItems = state.items.slice();
  if (envelope.planId && envelope.workflowState) {
    const idx = nextItems.findIndex((item) => item.id === envelope.planId);
    if (idx >= 0) {
      nextItems[idx] = {
        ...nextItems[idx],
        workflowState: envelope.workflowState,
        updatedAt: Math.max(nextItems[idx].updatedAt || 0, envelope.timestamp || 0),
      };
    }
  }
  nextItems.sort((a, b) => (Number(b.updatedAt) || 0) - (Number(a.updatedAt) || 0));

  const counts = isValidBucketCounts(envelope.detail.counts)
    ? (envelope.detail.counts as WorkflowBucketCounts)
    : computeBucketCounts(nextItems);

  if (tracker && envelope.planId && envelope.seq > 0) {
    tracker.advance(envelope.planId, envelope.seq);
  }
  return { counts, items: nextItems };
}

export function shouldShowWorkflowInboxLink(plan: WorkflowLinkCandidate | null | undefined): boolean {
  if (!plan) return false;
  const targetId = resolveWorkflowTargetId(plan);
  if (!targetId) return false;
  return plan.executionEngine === 'STATE_MACHINE'
    || Boolean(plan.workflowPlanId)
    || Boolean(plan.workflowState);
}

export function buildWorkflowPlanHref(plan: WorkflowLinkCandidate | null | undefined): string {
  const targetId = resolveWorkflowTargetId(plan);
  if (!targetId) return '';
  return `/workflows.html?planId=${encodeURIComponent(targetId)}`;
}

function resolveWorkflowTargetId(plan: WorkflowLinkCandidate | null | undefined): string {
  if (!plan) return '';
  if (typeof plan.workflowPlanId === 'string' && plan.workflowPlanId.trim()) {
    return plan.workflowPlanId.trim();
  }
  if (plan.executionEngine === 'STATE_MACHINE' && typeof plan.id === 'string' && plan.id.trim()) {
    return plan.id.trim();
  }
  if (plan.workflowState && typeof plan.id === 'string' && plan.id.trim()) {
    return plan.id.trim();
  }
  return '';
}

function upsertArtifact(artifacts: StageArtifact[], item: StageArtifact): StageArtifact[] {
  const idx = artifacts.findIndex((a) => a.path === item.path);
  if (idx >= 0) {
    const copy = artifacts.slice();
    copy[idx] = { ...copy[idx], ...item };
    return copy;
  }
  return [...artifacts, item];
}

function isValidBucketCounts(value: unknown): value is WorkflowBucketCounts {
  if (!value || typeof value !== 'object') return false;
  const obj = value as Record<string, unknown>;
  return typeof obj.actionRequired === 'number'
    && typeof obj.running === 'number'
    && typeof obj.review === 'number'
    && typeof obj.archived === 'number';
}

export function generateClientRequestId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `wf-${crypto.randomUUID()}`;
  }
  return `wf-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

export function formatWorkflowTimestamp(epochMs?: number | null): string {
  if (!epochMs || !Number.isFinite(epochMs)) return '—';
  const date = new Date(epochMs);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`;
}
