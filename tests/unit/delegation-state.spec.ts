/**
 * Unit tests for dynamic delegation state reducer, diff aggregation,
 * card action visibility, and orchestration policy form validation.
 *
 * @author zhourui
 * @since 2026-12-19
 */
import { describe, expect, it } from 'vitest';
import {
  applyDelegationEvent,
  applyWorktreeActionResult,
  delegationCardActions,
  delegationStatusMeta,
  integrationStatusMeta,
  mergeDelegationSnapshots,
  summarizeWorktreeDiff,
  type DelegationCardState,
  type DelegationView,
  type DelegationWorktree,
} from '../../frontend/js/lib/delegation-state';
import {
  buildOrchestrationPolicyPayload,
  defaultOrchestrationPolicyForm,
  formatOrchestrationSummary,
  fromApiOrchestrationPolicy,
} from '../../frontend/js/lib/orchestration-policy';

const sampleWorktree: DelegationWorktree = {
  worktreeRoot: '/tmp/wt/run-1/del-1',
  integrationStatus: 'UNMERGED',
  cleanupStatus: 'ACTIVE',
  repos: [
    {
      repoRelPath: 'service-a',
      baseCommit: '1111111111111111111111111111111111111111',
      worktreePath: '/tmp/wt/run-1/del-1/service-a',
      privateRef: 'refs/heads/wt-del/alice/r1/d1',
      headCommit: '2222222222222222222222222222222222222222',
      changedFilesCount: 2,
      insertions: 15,
      deletions: 3,
      diffStat: 'a.java | 10 ++++++++--\n',
      hasChanges: true,
      dirtyBaselineApplied: true,
    },
    {
      repoRelPath: 'service-b',
      baseCommit: '3333333333333333333333333333333333333333',
      worktreePath: '/tmp/wt/run-1/del-1/service-b',
      privateRef: 'wt-del/alice/r1/d1',
      headCommit: '4444444444444444444444444444444444444444',
      changedFilesCount: 1,
      insertions: 5,
      deletions: 1,
      diffStat: 'b.ts | 6 +++++-\n',
      hasChanges: true,
      dirtyBaselineApplied: false,
    },
  ],
};

describe('delegation-state reducer', () => {
  it('handles all 5 SSE event types in order and ignores invalid payloads', () => {
    let cards: DelegationCardState[] = [];
    cards = applyDelegationEvent(cards, 'run-1', 'delegation_created', 'not-json');
    expect(cards).toEqual([]);

    cards = applyDelegationEvent(cards, 'run-1', 'delegation_created', JSON.stringify({
      delegationId: 'del-2',
      agentId: 'agent-c',
      mentionName: 'coder',
      displayName: 'Coder',
      revision: 2,
      sequenceNo: 2,
      workspaceMode: 'ISOLATED_WRITE',
      status: 'PENDING',
      integrationStatus: 'NONE',
      cleanupStatus: 'NONE',
    }));
    cards = applyDelegationEvent(cards, 'run-1', 'delegation_created', JSON.stringify({
      delegationId: 'del-1',
      agentId: 'agent-r',
      mentionName: 'reviewer',
      displayName: 'Reviewer',
      revision: 1,
      sequenceNo: 1,
      workspaceMode: 'READ_ONLY',
      status: 'RUNNING',
      integrationStatus: 'NONE',
      cleanupStatus: 'NONE',
    }));
    expect(cards.map((c) => c.delegationId)).toEqual(['del-1', 'del-2']);

    cards = applyDelegationEvent(cards, 'run-1', 'delegation_delta', JSON.stringify({
      delegationId: 'del-2',
      text: 'part-1 ',
    }));
    cards = applyDelegationEvent(cards, 'run-1', 'delegation_delta', JSON.stringify({
      delegationId: 'del-2',
      text: 'part-2',
    }));
    expect(cards[1].output).toBe('part-1 part-2');

    cards = applyDelegationEvent(cards, 'run-1', 'delegation_status', JSON.stringify({
      delegationId: 'del-2',
      status: 'SNAPSHOTTING',
      worktree: sampleWorktree,
    }));
    expect(cards[1].status).toBe('SNAPSHOTTING');
    expect(cards[1].output).toBe('part-1 part-2');
    expect(cards[1].worktree?.repos).toHaveLength(2);

    cards = applyDelegationEvent(cards, 'run-1', 'delegation_result', JSON.stringify({
      delegationId: 'del-2',
      status: 'SUCCEEDED',
      output: 'final authoritative output',
      worktree: sampleWorktree,
      integrationStatus: 'UNMERGED',
      cleanupStatus: 'ACTIVE',
      failureCode: null,
      publicError: null,
    }));
    expect(cards[1].output).toBe('final authoritative output');
    expect(cards[1].status).toBe('SUCCEEDED');

    cards = applyDelegationEvent(cards, 'run-1', 'delegation_integrated', JSON.stringify({
      delegationId: 'del-2',
      integrationStatus: 'CONFLICT',
      conflictFiles: ['service-a/a.java'],
      message: 'merge conflict detected',
    }));
    expect(cards[1].integrationStatus).toBe('CONFLICT');
    expect(cards[1].conflictFiles).toEqual(['service-a/a.java']);
    expect(cards[1].worktree?.integrationStatus).toBe('CONFLICT');

    cards = applyDelegationEvent(cards, 'run-1', 'delegation_integrated', JSON.stringify({
      delegationId: 'del-2',
      integrationStatus: 'INTEGRATED',
      cleanupStatus: 'CLEANED',
      message: 'merged and cleaned',
    }));
    expect(cards[1].integrationStatus).toBe('INTEGRATED');
    expect(cards[1].cleanupStatus).toBe('CLEANED');
    expect(cards[1].conflictFiles).toEqual([]);
    expect(cards[1].worktree?.cleanupStatus).toBe('CLEANED');
  });

  it('merges REST snapshots idempotently and applies manual worktree action results', () => {
    const view: DelegationView = {
      delegationId: 'del-2',
      agentId: 'agent-c',
      mentionName: 'coder',
      displayName: 'Coder',
      revision: 2,
      sequenceNo: 2,
      resumedFromId: null,
      workspaceMode: 'ISOLATED_WRITE',
      status: 'SUCCEEDED',
      output: 'done',
      worktree: sampleWorktree,
      integrationStatus: 'UNMERGED',
      cleanupStatus: 'ACTIVE',
      failureCode: null,
      publicError: null,
    };
    const merged = mergeDelegationSnapshots([], 'run-1', [view]);
    expect(merged).toHaveLength(1);
    expect(merged[0].runId).toBe('run-1');

    const conflicted = applyWorktreeActionResult(merged, {
      delegationId: 'del-2',
      integrationStatus: 'CONFLICT',
      cleanupStatus: 'ACTIVE',
      conflictFiles: ['a.java'],
      message: 'conflict',
    });
    expect(conflicted[0].conflictFiles).toEqual(['a.java']);

    const discarded = applyWorktreeActionResult(conflicted, {
      delegationId: 'del-2',
      integrationStatus: 'DISCARDED',
      cleanupStatus: 'CLEANED',
      conflictFiles: [],
      message: 'discarded',
    });
    expect(discarded[0].integrationStatus).toBe('DISCARDED');
    expect(discarded[0].cleanupStatus).toBe('CLEANED');
    expect(discarded[0].conflictFiles).toEqual([]);
    expect(discarded[0].worktree?.integrationStatus).toBe('DISCARDED');
  });

  it('summarizes multi-repo worktree diff metrics and strips private ref prefix', () => {
    const summary = summarizeWorktreeDiff(sampleWorktree);
    expect(summary).not.toBeNull();
    expect(summary?.repoCount).toBe(2);
    expect(summary?.changedFilesCount).toBe(3);
    expect(summary?.insertions).toBe(20);
    expect(summary?.deletions).toBe(4);
    expect(summary?.hasChanges).toBe(true);
    expect(summary?.dirtyBaselineApplied).toBe(true);
    expect(summary?.shortBranch).toBe('r1/d1');
    expect(summary?.diffStats).toHaveLength(2);
    expect(summarizeWorktreeDiff(null)).toBeNull();
  });

  it('computes action visibility matrix accurately across modes and statuses', () => {
    const base: DelegationCardState = {
      runId: 'run-1',
      delegationId: 'del-1',
      agentId: 'a',
      mentionName: 'coder',
      displayName: 'Coder',
      revision: 1,
      sequenceNo: 1,
      resumedFromId: null,
      workspaceMode: 'READ_ONLY',
      status: 'RUNNING',
      output: '',
      worktree: null,
      integrationStatus: 'NONE',
      cleanupStatus: 'NONE',
      failureCode: null,
      publicError: null,
      conflictFiles: [],
      actionMessage: '',
    };

    expect(delegationCardActions(base)).toEqual({
      canStop: true, canIntegrate: false, canDiscard: false, canCleanup: false,
    });
    expect(delegationCardActions({ ...base, status: 'SUCCEEDED' })).toEqual({
      canStop: false, canIntegrate: false, canDiscard: false, canCleanup: false,
    });

    const writeUnmerged: DelegationCardState = {
      ...base,
      workspaceMode: 'ISOLATED_WRITE',
      status: 'SUCCEEDED',
      worktree: sampleWorktree,
      integrationStatus: 'UNMERGED',
      cleanupStatus: 'ACTIVE',
    };
    expect(delegationCardActions(writeUnmerged)).toEqual({
      canStop: false, canIntegrate: true, canDiscard: true, canCleanup: false,
    });
    expect(delegationCardActions({ ...writeUnmerged, integrationStatus: 'CONFLICT' })).toEqual({
      canStop: false, canIntegrate: true, canDiscard: true, canCleanup: false,
    });
    expect(delegationCardActions({ ...writeUnmerged, integrationStatus: 'INTEGRATED' })).toEqual({
      canStop: false, canIntegrate: false, canDiscard: false, canCleanup: true,
    });
    expect(delegationCardActions({ ...writeUnmerged, integrationStatus: 'DISCARDED', cleanupStatus: 'CLEANED' })).toEqual({
      canStop: false, canIntegrate: false, canDiscard: false, canCleanup: false,
    });
    expect(delegationStatusMeta('SNAPSHOTTING').label).toBe('快照中');
    expect(integrationStatusMeta('INTEGRATED', 'CLEANED')?.label).toBe('已合入 · 已清理');
  });
});

describe('orchestration-policy helpers', () => {
  it('returns null when disabled and validates allow-list and ranges when enabled', () => {
    const disabled = defaultOrchestrationPolicyForm();
    expect(buildOrchestrationPolicyPayload(disabled)).toEqual({ ok: true, payload: null });
    expect(formatOrchestrationSummary(null)).toBe('未开启');

    const emptyAllowList = {
      ...disabled,
      enabled: true,
      roleScopeMode: 'ALLOW_LIST' as const,
      allowedAgentIds: ['  ', ''],
    };
    expect(buildOrchestrationPolicyPayload(emptyAllowList).ok).toBe(false);

    expect(buildOrchestrationPolicyPayload({
      ...disabled, enabled: true, maxConcurrentDelegations: 7,
    }).ok).toBe(false);
    expect(buildOrchestrationPolicyPayload({
      ...disabled, enabled: true, maxTotalDelegations: 31,
    }).ok).toBe(false);
    expect(buildOrchestrationPolicyPayload({
      ...disabled, enabled: true, maxDelegationTimeoutSeconds: 10,
    }).ok).toBe(false);

    const validAllowList = buildOrchestrationPolicyPayload({
      enabled: true,
      roleScopeMode: 'ALLOW_LIST',
      allowedAgentIds: ['a1', ' a1 ', 'a2'],
      maxConcurrentDelegations: 3,
      maxTotalDelegations: 12,
      maxDelegationTimeoutSeconds: 900,
      integrationMode: 'MANUAL_REVIEW',
    });
    expect(validAllowList).toEqual({
      ok: true,
      payload: {
        enabled: true,
        roleScopeMode: 'ALLOW_LIST',
        allowedAgentIds: ['a1', 'a2'],
        maxConcurrentDelegations: 3,
        maxTotalDelegations: 12,
        maxDelegationTimeoutSeconds: 900,
        integrationMode: 'MANUAL_REVIEW',
      },
    });
    if (validAllowList.ok && validAllowList.payload) {
      expect(formatOrchestrationSummary(validAllowList.payload)).toBe('人工审阅');
      expect(fromApiOrchestrationPolicy(validAllowList.payload).allowedAgentIds).toEqual(['a1', 'a2']);
    }

    const allGranted = buildOrchestrationPolicyPayload({
      ...disabled,
      enabled: true,
      roleScopeMode: 'ALL_GRANTED',
      allowedAgentIds: ['should-be-cleared'],
    });
    expect(allGranted.ok && allGranted.payload?.allowedAgentIds).toEqual([]);
  });
});
