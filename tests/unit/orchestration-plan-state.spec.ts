/**
 * Unit tests for orchestration-plan-state helpers.
 *
 * @author zhourui
 * @since 2026-12-20
 */
import { describe, expect, it } from 'vitest';
import type { DelegationCardState } from '../../frontend/js/lib/delegation-state';
import {
  canDecidePlan,
  canResumePlan,
  computePlanActionHint,
  formatDurationMs,
  groupPlanStages,
  parseOrchestrationPlanEvent,
  planApprovalMeta,
  summarizePlanProgress,
  type OrchestrationPlanView,
} from '../../frontend/js/lib/orchestration-plan-state';

const samplePlan: OrchestrationPlanView = {
  parentRunId: 'run-1',
  revision: 1,
  summary: 'Two parallel writes then serial review',
  approvalMode: 'CONFIRM_BEFORE_RUN',
  approvalStatus: 'PENDING_APPROVAL',
  approvalComment: null,
  steps: [
    {
      stepId: 's-alpha',
      title: 'Update alpha',
      description: '',
      roleMention: 'writer',
      dependsOn: [],
      fileScope: ['alpha.txt'],
      stageIndex: 1,
    },
    {
      stepId: 's-beta',
      title: 'Update beta',
      description: '',
      roleMention: 'writer',
      dependsOn: [],
      fileScope: ['beta.txt'],
      stageIndex: 1,
    },
    {
      stepId: 's-verify',
      title: 'Verify both',
      description: '',
      roleMention: 'reader',
      dependsOn: ['s-alpha', 's-beta'],
      fileScope: ['alpha.txt', 'beta.txt'],
      stageIndex: 2,
    },
  ],
};

function makeCard(overrides: Partial<DelegationCardState>): DelegationCardState {
  return {
    runId: 'run-1',
    delegationId: 'del-1',
    agentId: 'agent-1',
    mentionName: 'writer',
    displayName: 'Writer',
    revision: 1,
    sequenceNo: 1,
    resumedFromId: null,
    workspaceMode: 'ISOLATED_WRITE',
    status: 'SUCCEEDED',
    output: 'done',
    worktree: null,
    integrationStatus: 'UNMERGED',
    cleanupStatus: 'ACTIVE',
    failureCode: null,
    publicError: null,
    conflictFiles: [],
    actionMessage: '',
    ...overrides,
  };
}

describe('orchestration-plan-state', () => {
  it('parses valid SSE payloads and rejects malformed ones', () => {
    expect(parseOrchestrationPlanEvent('bad-json')).toBeNull();
    expect(parseOrchestrationPlanEvent('{}')).toBeNull();

    const parsed = parseOrchestrationPlanEvent(JSON.stringify(samplePlan));
    expect(parsed?.parentRunId).toBe('run-1');
    expect(parsed?.approvalMode).toBe('CONFIRM_BEFORE_RUN');
    expect(parsed?.steps).toHaveLength(3);
  });

  it('determines approval gating and badge metadata', () => {
    expect(canDecidePlan(samplePlan)).toBe(true);
    expect(canDecidePlan({ ...samplePlan, approvalStatus: 'APPROVED' })).toBe(false);
    expect(canDecidePlan({ ...samplePlan, approvalMode: 'AUTO_EXECUTE' })).toBe(false);
    expect(planApprovalMeta('PENDING_APPROVAL').label).toBe('待确认');
    expect(planApprovalMeta('APPROVED').label).toBe('已确认');
    expect(planApprovalMeta('REJECTED').label).toBe('已驳回');
    expect(planApprovalMeta('NOT_REQUIRED').label).toBe('自动执行');
  });

  it('groups parallel and serial stages and binds latest delegation state', () => {
    const delegations = [
      makeCard({ delegationId: 'd1', sequenceNo: 1, planStepId: 's-alpha', status: 'FAILED' }),
      makeCard({ delegationId: 'd2', sequenceNo: 2, planStepId: 's-alpha', status: 'SUCCEEDED' }),
      makeCard({ delegationId: 'd3', sequenceNo: 3, planStepId: 's-beta', status: 'RUNNING' }),
    ];
    const stages = groupPlanStages(samplePlan, delegations);
    expect(stages).toHaveLength(2);
    expect(stages[0].mode).toBe('PARALLEL');
    expect(stages[0].steps).toHaveLength(2);
    expect(stages[0].steps[0].delegationId).toBe('d2');
    expect(stages[0].steps[0].sequenceNo).toBe(2);
    expect(stages[0].steps[0].status).toBe('SUCCEEDED');
    expect(stages[0].steps[0].attemptCount).toBe(2);
    expect(stages[0].steps[1].status).toBe('RUNNING');
    expect(stages[1].mode).toBe('SERIAL');
    expect(stages[1].steps[0].status).toBe('WAITING');
    expect(stages[1].steps[0].statusLabel).toBe('待派发');

    expect(summarizePlanProgress(stages)).toEqual({
      total: 3,
      completed: 1,
      active: 1,
      failed: 0,
    });
  });

  it('supports APPROVAL_GATE checkpoints, deniedPaths, and progress counts', () => {
    const gatedPlan = parseOrchestrationPlanEvent(JSON.stringify({
      parentRunId: 'run-2',
      revision: 2,
      summary: 'Gated flow',
      approvalMode: 'AUTO_EXECUTE',
      approvalStatus: 'NOT_REQUIRED',
      steps: [
        {
          stepId: 's1',
          title: 'Scout',
          description: '',
          roleMention: 'aiflow-scout',
          stepType: 'TASK',
          dependsOn: [],
          fileScope: ['src/'],
          deniedPaths: ['config/locked.json'],
          metadata: { priority: 'high', owner: 'arch' },
          stageIndex: 1,
        },
        {
          stepId: 'gate-impl',
          title: 'Approve impl',
          description: '',
          roleMention: 'user-gate',
          stepType: 'APPROVAL_GATE',
          dependsOn: ['s1'],
          fileScope: [],
          stageIndex: 2,
        },
      ],
      stepCheckpoints: {
        'gate-impl': {
          stepId: 'gate-impl',
          status: 'PENDING_APPROVAL',
          round: 1,
          summary: 'Ready to implement multiply',
          artifacts: ['docs/design.md'],
          decisionComment: null,
        },
      },
    }));
    expect(gatedPlan).not.toBeNull();
    expect(gatedPlan?.steps[0].deniedPaths).toEqual(['config/locked.json']);
    expect(gatedPlan?.steps[0].metadata).toEqual({ priority: 'high', owner: 'arch' });
    const stages = groupPlanStages(gatedPlan, []);
    const gateRuntime = stages[1].steps[0];
    expect(gateRuntime.canDecideCheckpoint).toBe(true);
    expect(gateRuntime.statusLabel).toBe('待放行');
    expect(gateRuntime.checkpoint?.artifacts).toEqual(['docs/design.md']);
    expect(summarizePlanProgress(stages)).toEqual({ total: 2, completed: 0, active: 1, failed: 0 });

    const approvedStages = groupPlanStages({
      ...gatedPlan!,
      stepCheckpoints: {
        'gate-impl': { ...gatedPlan!.stepCheckpoints!['gate-impl'], status: 'APPROVED' },
      },
    }, []);
    expect(approvedStages[1].steps[0].statusLabel).toBe('已放行');
    expect(approvedStages[1].steps[0].canDecideCheckpoint).toBe(false);
    expect(summarizePlanProgress(approvedStages)).toEqual({ total: 2, completed: 1, active: 0, failed: 0 });
  });

  it('computes durationLabel, canRetry, blockedBy, and plan action hints', () => {
    const delegations = [
      makeCard({
        delegationId: 'd-fail',
        sequenceNo: 1,
        planStepId: 's-alpha',
        status: 'FAILED',
        startedAt: '2026-12-20T10:00:00Z',
        finishedAt: '2026-12-20T10:01:24Z',
      }),
    ];
    const stages = groupPlanStages({ ...samplePlan, approvalStatus: 'APPROVED' }, delegations);
    const alpha = stages[0].steps[0];
    const verify = stages[1].steps[0];
    expect(alpha.durationLabel).toBe('1m 24s');
    expect(alpha.canRetry).toBe(true);
    expect(verify.blockedBy).toEqual(['s-alpha', 's-beta']);
    expect(formatDurationMs(420)).toBe('420ms');
    expect(formatDurationMs(8000)).toBe('8s');
    expect(computePlanActionHint({ ...samplePlan, approvalStatus: 'APPROVED' }, stages).label)
      .toBe('存在失败步骤');
  });

  it('determines canResumePlan for terminal incomplete vs active or completed plans', () => {
    const approvedPlan: OrchestrationPlanView = { ...samplePlan, approvalStatus: 'APPROVED' };
    const incompleteStages = groupPlanStages(approvedPlan, [
      makeCard({ delegationId: 'd1', sequenceNo: 1, planStepId: 's-alpha', status: 'SUCCEEDED' }),
      makeCard({ delegationId: 'd2', sequenceNo: 2, planStepId: 's-beta', status: 'INTERRUPTED' }),
    ]);
    expect(canResumePlan(approvedPlan, incompleteStages, false)).toBe(true);
    expect(canResumePlan(approvedPlan, incompleteStages, true)).toBe(false);
    expect(canResumePlan(samplePlan, incompleteStages, false)).toBe(false);

    const completeStages = groupPlanStages(approvedPlan, [
      makeCard({ delegationId: 'd1', sequenceNo: 1, planStepId: 's-alpha', status: 'SUCCEEDED' }),
      makeCard({ delegationId: 'd2', sequenceNo: 2, planStepId: 's-beta', status: 'SUCCEEDED' }),
      makeCard({ delegationId: 'd3', sequenceNo: 3, planStepId: 's-verify', status: 'SUCCEEDED' }),
    ]);
    expect(canResumePlan(approvedPlan, completeStages, false)).toBe(false);
  });
});
