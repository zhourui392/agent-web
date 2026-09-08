/**
 * Workbench 托管交付纯逻辑：就绪、幂等键与 409 冲突。
 *
 * @author alex
 * @since 2026-09-08
 */
import { describe, expect, it } from 'vitest';
import { ApiError } from '../../frontend/js/api/client.js';
import {
  classifyHandoffConflict,
  evaluateCandidateReadiness,
  handoffRequestFingerprint,
  isDeliveryFeatureUnavailable,
  parseBoundRequirement,
  resolveHandoffIdempotencyKey,
  resolveHandoffTargetGeneration,
  resolveNewerCandidateNotice,
  resolveNextStageTarget,
  serializeBoundRequirement,
  shouldSilentRetryHandoff,
  boundRequirementStorageKey,
  handoffRecoveryStorageKey,
} from '../../frontend/js/lib/workbench-delivery.js';

function requirementsJson(overrides: Record<string, unknown> = {}): string {
  const body = {
    goal: '修复登录超时',
    scope: { included: ['登录'], excluded: [] },
    requirements: [{ id: 'R1', description: '可重试', decisionStatus: 'PROPOSED' }],
    scenarios: [{
      id: 'S1',
      requirementIds: ['R1'],
      given: '超时',
      when: '重试',
      then: '成功',
    }],
    constraints: [],
    openQuestions: [],
    ...overrides,
  };
  return JSON.stringify({ contractId: 'requirements.v1', body });
}

describe('workbench delivery pure logic', () => {
  it('reuses the same idempotency key for an unchanged handoff fingerprint', () => {
    const fingerprint = handoffRequestFingerprint({
      candidateId: 'cand-1',
      candidateVersion: 0,
      expectedContextVersion: 0,
      expectedWorkbenchVersion: 3,
      targetStageInstanceIdentifier: 'stage-design',
      targetConversationGeneration: 1,
    });
    const first = resolveHandoffIdempotencyKey(null, fingerprint);
    const second = resolveHandoffIdempotencyKey(first, fingerprint);
    expect(second.idempotencyKey).toBe(first.idempotencyKey);
    expect(second.fingerprint).toBe(fingerprint);
  });

  it('rotates the idempotency key when the handoff fingerprint changes', () => {
    const firstFingerprint = handoffRequestFingerprint({
      candidateId: 'cand-1',
      candidateVersion: 0,
      expectedContextVersion: 0,
      expectedWorkbenchVersion: 3,
      targetStageInstanceIdentifier: 'stage-design',
      targetConversationGeneration: 1,
    });
    const secondFingerprint = handoffRequestFingerprint({
      candidateId: 'cand-2',
      candidateVersion: 0,
      expectedContextVersion: 0,
      expectedWorkbenchVersion: 3,
      targetStageInstanceIdentifier: 'stage-design',
      targetConversationGeneration: 1,
    });
    const first = resolveHandoffIdempotencyKey(null, firstFingerprint);
    const second = resolveHandoffIdempotencyKey(first, secondFingerprint);
    expect(second.idempotencyKey).not.toBe(first.idempotencyKey);
  });

  it('force-rotates after idempotency conflict without silent retry', () => {
    const fingerprint = handoffRequestFingerprint({
      candidateId: 'cand-1',
      candidateVersion: 0,
      expectedContextVersion: 0,
      expectedWorkbenchVersion: 3,
      targetStageInstanceIdentifier: 'stage-design',
      targetConversationGeneration: 1,
    });
    const previous = resolveHandoffIdempotencyKey(null, fingerprint);
    const conflict = classifyHandoffConflict(new ApiError(
      409,
      { code: 'WORKBENCH_HANDOFF_IDEMPOTENCY_CONFLICT', message: 'conflict' },
      'conflict',
    ));
    expect(conflict?.kind).toBe('idempotency');
    expect(shouldSilentRetryHandoff(conflict)).toBe(false);
    const rotated = resolveHandoffIdempotencyKey(previous, fingerprint, {
      forceRotate: true,
    });
    expect(rotated.idempotencyKey).not.toBe(previous.idempotencyKey);
  });

  it('shows version conflicts without silent refresh-and-retry', () => {
    const conflict = classifyHandoffConflict(new ApiError(
      409,
      { code: 'WORKBENCH_HANDOFF_VERSION_CONFLICT', message: 'stale' },
      'stale',
    ));
    expect(conflict?.kind).toBe('version');
    expect(shouldSilentRetryHandoff(conflict)).toBe(false);
    expect(conflict?.message).toContain('刷新');
  });

  it('evaluates requirements candidate readiness and open questions', () => {
    const ready = evaluateCandidateReadiness({
      contractId: 'requirements.v1',
      canonicalJson: requirementsJson(),
    });
    expect(ready.ready).toBe(true);
    expect(ready.missingFields).toEqual([]);

    const blocked = evaluateCandidateReadiness({
      contractId: 'requirements.v1',
      canonicalJson: requirementsJson({
        goal: '',
        openQuestions: [{
          id: 'Q1',
          question: '是否支持 SSO？',
          category: 'BUSINESS',
          blocking: true,
          status: 'OPEN',
        }],
      }),
    });
    expect(blocked.ready).toBe(false);
    expect(blocked.missingFields).toContain('goal');
    expect(blocked.blockingBusinessQuestionIds).toEqual(['Q1']);
    expect(blocked.openQuestions[0]?.question).toBe('是否支持 SSO？');
  });

  it('hides delivery UI for feature-off and not-found style responses', () => {
    expect(isDeliveryFeatureUnavailable(new ApiError(
      405,
      { code: 'DELIVERY_DISABLED', message: 'off' },
      'off',
    ))).toBe(true);
    expect(isDeliveryFeatureUnavailable(new ApiError(
      404,
      { code: 'WORKBENCH_DELIVERY_NOT_FOUND', message: 'missing' },
      'missing',
    ))).toBe(true);
    expect(isDeliveryFeatureUnavailable(new ApiError(
      500,
      { code: 'SERVER', message: 'boom' },
      'boom',
    ))).toBe(false);
  });

  it('resolves the next stage target and positive handoff generation', () => {
    const target = resolveNextStageTarget([
      {
        stageInstanceIdentifier: 'stage-req',
        displayName: '需求',
        conversationGeneration: 0,
        sequenceNumber: 10,
      },
      {
        stageInstanceIdentifier: 'stage-design',
        displayName: '技术设计',
        conversationGeneration: 0,
        sequenceNumber: 20,
      },
    ], 'stage-req');
    expect(target?.stageInstanceIdentifier).toBe('stage-design');
    expect(resolveHandoffTargetGeneration(0)).toBe(1);
    expect(resolveHandoffTargetGeneration(2)).toBe(2);
  });

  it('round-trips bound requirement recovery state', () => {
    const raw = serializeBoundRequirement({
      workbenchId: 'wb-1',
      stageInstanceIdentifier: 'stage-design',
      conversationGeneration: 1,
      handoffId: 'handoff-1',
      artifactId: 'art-1',
      artifactRevision: 2,
      title: '登录需求',
    });
    expect(parseBoundRequirement(raw)).toEqual({
      workbenchId: 'wb-1',
      stageInstanceIdentifier: 'stage-design',
      conversationGeneration: 1,
      handoffId: 'handoff-1',
      artifactId: 'art-1',
      artifactRevision: 2,
      title: '登录需求',
    });
    expect(parseBoundRequirement('{broken')).toBeNull();
  });

  it('keeps handoff recovery storage keys stable across refresh (T15)', () => {
    expect(handoffRecoveryStorageKey('wb/1')).toBe(
      'workbench.delivery.handoff:wb%2F1',
    );
    expect(boundRequirementStorageKey('wb-1', 'stage-design', 1)).toBe(
      'workbench.delivery.bound:wb-1:stage-design:1',
    );
    const first = resolveHandoffIdempotencyKey(null, 'fp-stable');
    const afterRefresh = resolveHandoffIdempotencyKey(first, 'fp-stable');
    expect(afterRefresh.idempotencyKey).toBe(first.idempotencyKey);
  });

  it('shows T10 notice when bound revision has a newer draft candidate', () => {
    expect(resolveNewerCandidateNotice({
      bound: {
        workbenchId: 'wb-1',
        stageInstanceIdentifier: 'stage-design',
        conversationGeneration: 1,
        handoffId: 'handoff-1',
        artifactId: 'art-req-1',
        artifactRevision: 1,
        title: '登录需求 v1',
      },
      candidates: [{ artifactId: 'art-req-1', status: 'DRAFT' }],
    })).toBe('当前依据 v1，有新候选待确认');
  });

  it('omits T10 notice when no newer draft exists for the bound artifact', () => {
    expect(resolveNewerCandidateNotice({
      bound: {
        workbenchId: 'wb-1',
        stageInstanceIdentifier: 'stage-design',
        conversationGeneration: 1,
        handoffId: 'handoff-1',
        artifactId: 'art-req-1',
        artifactRevision: 1,
        title: '登录需求 v1',
      },
      candidates: [
        { artifactId: 'art-other', status: 'DRAFT' },
        { artifactId: 'art-req-1', status: 'PUBLISHED' },
      ],
    })).toBeNull();
  });
});
