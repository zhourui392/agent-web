/**
 * Workbench 托管交付前端纯逻辑：就绪诊断、幂等键与 409 冲突处理。
 *
 * @author alex
 * @since 2026-09-08
 */
import { ApiError } from '../api/client';
import type { DeliveryCandidateView } from '../api/workbench-delivery';

export interface DeliveryOpenQuestion {
  id: string;
  question: string;
  category: string;
  blocking: boolean;
  status: string;
  resolution: string | null;
}

export interface DeliveryReadiness {
  ready: boolean;
  missingFields: string[];
  blockingBusinessQuestionIds: string[];
  openQuestions: DeliveryOpenQuestion[];
}

export type DeliveryFeatureAvailability =
  | 'unknown'
  | 'enabled'
  | 'disabled';

export type HandoffConflictKind =
  | 'version'
  | 'idempotency'
  | 'requirements_not_ready'
  | 'already_bound'
  | 'other';

export interface HandoffConflict {
  kind: HandoffConflictKind;
  code: string;
  message: string;
}

export interface HandoffIdempotencySession {
  fingerprint: string;
  idempotencyKey: string;
}

export interface BoundRequirementBinding {
  workbenchId: string;
  stageInstanceIdentifier: string;
  conversationGeneration: number;
  handoffId: string;
  artifactId: string;
  artifactRevision: number;
  title: string;
}

export interface DeliveryStageTarget {
  stageInstanceIdentifier: string;
  displayName: string;
  conversationGeneration: number;
  sequenceNumber: number;
}

const REQUIREMENTS_V1 = 'requirements.v1';

const CONFLICT_MESSAGES: Record<string, string> = {
  WORKBENCH_HANDOFF_VERSION_CONFLICT:
    '工作台或成果版本已变化，请刷新后重新确认，勿静默重试。',
  WORKBENCH_HANDOFF_IDEMPOTENCY_CONFLICT:
    '同一幂等键已用于不同确认内容，请刷新页面后重新发起交接。',
  REQUIREMENTS_NOT_READY:
    '需求尚未就绪：存在缺项或未解决的阻塞业务问题。',
  STAGE_HANDOFF_ALREADY_BOUND:
    '目标阶段当前代次已绑定需求输入；请继续现有会话或重启代次后再确认。',
  STAGE_INPUT_REQUIRED:
    '目标阶段需要先完成需求交接才能运行。',
};

export function newDeliveryIdempotencyKey(): string {
  const cryptoObj = globalThis.crypto;
  if (cryptoObj && typeof cryptoObj.randomUUID === 'function') {
    return cryptoObj.randomUUID();
  }
  return `wb-handoff-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

export function handoffRequestFingerprint(input: {
  candidateId: string;
  candidateVersion: number;
  expectedContextVersion: number;
  expectedWorkbenchVersion: number;
  targetStageInstanceIdentifier: string;
  targetConversationGeneration: number;
  runMode?: string | null;
}): string {
  return [
    input.candidateId,
    String(input.candidateVersion),
    String(input.expectedContextVersion),
    String(input.expectedWorkbenchVersion),
    input.targetStageInstanceIdentifier,
    String(input.targetConversationGeneration),
    input.runMode ?? '',
  ].join('\u0000');
}

/**
 * 同指纹复用幂等键；指纹变化或冲突后轮换新键。
 */
export function resolveHandoffIdempotencyKey(
  previous: HandoffIdempotencySession | null,
  fingerprint: string,
  options: { forceRotate?: boolean } = {},
): HandoffIdempotencySession {
  if (!options.forceRotate
    && previous
    && previous.fingerprint === fingerprint
    && previous.idempotencyKey.trim()) {
    return previous;
  }
  return {
    fingerprint,
    idempotencyKey: newDeliveryIdempotencyKey(),
  };
}

export function classifyDeliveryFeatureError(
  error: unknown,
): DeliveryFeatureAvailability {
  if (!(error instanceof ApiError)) {
    return 'unknown';
  }
  const code = apiErrorCode(error);
  if (error.status === 405 || code === 'DELIVERY_DISABLED') {
    return 'disabled';
  }
  if (error.status === 404 || code === 'WORKBENCH_DELIVERY_NOT_FOUND') {
    return 'disabled';
  }
  return 'unknown';
}

export function isDeliveryFeatureUnavailable(error: unknown): boolean {
  return classifyDeliveryFeatureError(error) === 'disabled';
}

export function classifyHandoffConflict(error: unknown): HandoffConflict | null {
  if (!(error instanceof ApiError) || error.status !== 409) {
    return null;
  }
  const code = apiErrorCode(error);
  let kind: HandoffConflictKind = 'other';
  if (code === 'WORKBENCH_HANDOFF_VERSION_CONFLICT') {
    kind = 'version';
  } else if (code === 'WORKBENCH_HANDOFF_IDEMPOTENCY_CONFLICT') {
    kind = 'idempotency';
  } else if (code === 'REQUIREMENTS_NOT_READY') {
    kind = 'requirements_not_ready';
  } else if (code === 'STAGE_HANDOFF_ALREADY_BOUND') {
    kind = 'already_bound';
  }
  return {
    kind,
    code,
    message: CONFLICT_MESSAGES[code]
      || (error.message || '交接确认冲突，请刷新后处理。'),
  };
}

/**
 * 409 不得静默刷新版本并自动重发；调用方只展示冲突。
 */
export function shouldSilentRetryHandoff(_conflict: HandoffConflict | null): false {
  return false;
}

export function evaluateCandidateReadiness(
  candidate: Pick<DeliveryCandidateView, 'contractId' | 'canonicalJson'>,
): DeliveryReadiness {
  if (candidate.contractId !== REQUIREMENTS_V1) {
    return {
      ready: true,
      missingFields: [],
      blockingBusinessQuestionIds: [],
      openQuestions: [],
    };
  }
  const document = parseRequirementsBody(candidate.canonicalJson);
  if (!document) {
    return {
      ready: false,
      missingFields: ['canonicalJson'],
      blockingBusinessQuestionIds: [],
      openQuestions: [],
    };
  }
  const missing: string[] = [];
  if (!document.goal) missing.push('goal');
  if (document.includedScope.length === 0) missing.push('scope.included');
  if (document.requirements.length === 0) missing.push('requirements');
  if (document.scenarios.length === 0) missing.push('scenarios');

  const requirementIds = new Set<string>();
  for (const item of document.requirements) {
    if (!item.id || requirementIds.has(item.id)) {
      missing.push('requirements.id');
      break;
    }
    requirementIds.add(item.id);
  }
  for (const scenario of document.scenarios) {
    if (scenario.requirementIds.length === 0
      || scenario.requirementIds.some(id => !requirementIds.has(id))) {
      missing.push('scenarios.requirementIds');
      break;
    }
  }

  const blockingBusinessQuestionIds = document.openQuestions
    .filter(question => question.blocking
      && question.category === 'BUSINESS'
      && question.status === 'OPEN')
    .map(question => question.id);

  return {
    ready: missing.length === 0 && blockingBusinessQuestionIds.length === 0,
    missingFields: missing,
    blockingBusinessQuestionIds,
    openQuestions: document.openQuestions,
  };
}

export function resolveNextStageTarget(
  stages: readonly DeliveryStageTarget[],
  currentStageInstanceIdentifier: string,
): DeliveryStageTarget | null {
  const ordered = [...stages].sort(
    (left, right) => left.sequenceNumber - right.sequenceNumber,
  );
  const currentIndex = ordered.findIndex(stage => (
    stage.stageInstanceIdentifier === currentStageInstanceIdentifier
  ));
  if (currentIndex < 0 || currentIndex >= ordered.length - 1) {
    return null;
  }
  return ordered[currentIndex + 1] ?? null;
}

/**
 * 交接域要求代次为正；Stage 首会话可能仍为 0，此时按 API 合同上送 1。
 */
export function resolveHandoffTargetGeneration(
  conversationGeneration: number,
): number {
  if (!Number.isSafeInteger(conversationGeneration) || conversationGeneration < 1) {
    return 1;
  }
  return conversationGeneration;
}

/**
 * T10：设计已绑定 v1 后，同 artifact 出现 DRAFT 新候选时提示用户显式换代。
 */
export function resolveNewerCandidateNotice(input: {
  bound: BoundRequirementBinding | null;
  candidates: ReadonlyArray<Pick<DeliveryCandidateView, 'artifactId' | 'status'>>;
}): string | null {
  if (!input.bound) return null;
  const hasNewerDraft = input.candidates.some(candidate => (
    candidate.artifactId === input.bound!.artifactId
    && candidate.status === 'DRAFT'
  ));
  if (!hasNewerDraft) return null;
  return `当前依据 v${input.bound.artifactRevision}，有新候选待确认`;
}

export function boundRequirementStorageKey(
  workbenchId: string,
  stageInstanceIdentifier: string,
  conversationGeneration: number,
): string {
  return [
    'workbench.delivery.bound',
    encodeURIComponent(workbenchId),
    encodeURIComponent(stageInstanceIdentifier),
    String(conversationGeneration),
  ].join(':');
}

export function handoffRecoveryStorageKey(workbenchId: string): string {
  return `workbench.delivery.handoff:${encodeURIComponent(workbenchId)}`;
}

export function serializeBoundRequirement(
  binding: BoundRequirementBinding,
): string {
  return JSON.stringify(binding);
}

export function parseBoundRequirement(raw: string | null): BoundRequirementBinding | null {
  if (!raw) return null;
  try {
    const parsed = JSON.parse(raw) as Partial<BoundRequirementBinding>;
    const conversationGeneration = parsed.conversationGeneration;
    const artifactRevision = parsed.artifactRevision;
    if (!parsed.workbenchId
      || !parsed.stageInstanceIdentifier
      || !parsed.handoffId
      || !parsed.artifactId
      || typeof conversationGeneration !== 'number'
      || typeof artifactRevision !== 'number'
      || !Number.isSafeInteger(conversationGeneration)
      || !Number.isSafeInteger(artifactRevision)) {
      return null;
    }
    return {
      workbenchId: parsed.workbenchId,
      stageInstanceIdentifier: parsed.stageInstanceIdentifier,
      conversationGeneration,
      handoffId: parsed.handoffId,
      artifactId: parsed.artifactId,
      artifactRevision,
      title: typeof parsed.title === 'string' ? parsed.title : '',
    };
  } catch {
    return null;
  }
}

export function candidateStatusLabel(status: string): string {
  if (status === 'DRAFT') return '待确认';
  if (status === 'PUBLISHED') return '已发布';
  if (status === 'SUPERSEDED') return '已取代';
  return status;
}

export function readinessGapLabels(readiness: DeliveryReadiness): string[] {
  const gaps: string[] = [];
  for (const field of readiness.missingFields) {
    gaps.push(`缺项：${field}`);
  }
  for (const questionId of readiness.blockingBusinessQuestionIds) {
    const question = readiness.openQuestions.find(item => item.id === questionId);
    gaps.push(question
      ? `阻塞问题：${question.question || questionId}`
      : `阻塞问题：${questionId}`);
  }
  return gaps;
}

function apiErrorCode(error: ApiError): string {
  if (error.body && typeof error.body === 'object' && 'code' in error.body) {
    return String((error.body as { code?: unknown }).code ?? '');
  }
  return '';
}

interface RequirementsBody {
  goal: string;
  includedScope: string[];
  requirements: Array<{ id: string }>;
  scenarios: Array<{ requirementIds: string[] }>;
  openQuestions: DeliveryOpenQuestion[];
}

function parseRequirementsBody(canonicalJson: string): RequirementsBody | null {
  try {
    const root = JSON.parse(canonicalJson) as Record<string, unknown>;
    const body = (root.body && typeof root.body === 'object'
      ? root.body
      : root) as Record<string, unknown>;
    const scope = (body.scope && typeof body.scope === 'object'
      ? body.scope
      : {}) as Record<string, unknown>;
    return {
      goal: typeof body.goal === 'string' ? body.goal.trim() : '',
      includedScope: asStringList(scope.included),
      requirements: asRequirementList(body.requirements),
      scenarios: asScenarioList(body.scenarios),
      openQuestions: asOpenQuestions(body.openQuestions),
    };
  } catch {
    return null;
  }
}

function asStringList(value: unknown): string[] {
  if (!Array.isArray(value)) return [];
  return value
    .filter((item): item is string => typeof item === 'string' && item.trim() !== '')
    .map(item => item.trim());
}

function asRequirementList(value: unknown): Array<{ id: string }> {
  if (!Array.isArray(value)) return [];
  return value.map(item => {
    if (!item || typeof item !== 'object') return { id: '' };
    const id = (item as { id?: unknown }).id;
    return { id: typeof id === 'string' ? id : '' };
  });
}

function asScenarioList(value: unknown): Array<{ requirementIds: string[] }> {
  if (!Array.isArray(value)) return [];
  return value.map(item => {
    if (!item || typeof item !== 'object') return { requirementIds: [] };
    return {
      requirementIds: asStringList((item as { requirementIds?: unknown }).requirementIds),
    };
  });
}

function asOpenQuestions(value: unknown): DeliveryOpenQuestion[] {
  if (!Array.isArray(value)) return [];
  return value.map((item, index) => {
    if (!item || typeof item !== 'object') {
      return {
        id: `q-${index}`,
        question: '',
        category: 'BUSINESS',
        blocking: false,
        status: 'OPEN',
        resolution: null,
      };
    }
    const record = item as Record<string, unknown>;
    return {
      id: typeof record.id === 'string' && record.id ? record.id : `q-${index}`,
      question: typeof record.question === 'string' ? record.question : '',
      category: typeof record.category === 'string' ? record.category : 'BUSINESS',
      blocking: record.blocking === true || record.blocking === 'true',
      status: typeof record.status === 'string' ? record.status : 'OPEN',
      resolution: typeof record.resolution === 'string' ? record.resolution : null,
    };
  });
}
