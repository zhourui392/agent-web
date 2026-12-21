/**
 * Unit tests for workflow inbox pure state logic, SSE replay cursor,
 * OQ-1/OQ-2 UI contracts, and chat card link compatibility (T21).
 *
 * @author alex
 * @since 2026-12-20
 */
import { readFile } from 'node:fs/promises';
import { describe, expect, it } from 'vitest';
import {
  buildStageProgress,
  buildWorkflowPlanHref,
  classifyWorkflowBucket,
  computeBucketCounts,
  computeInboxBadgeCount,
  createCursorTracker,
  createInboxCursorTracker,
  filterPlansByBucket,
  groupTaskUnitsByStage,
  normalizeClarificationQuestions,
  parseWorkflowSseEvent,
  reduceWorkflowDetailEvent,
  reduceWorkflowInboxEvent,
  shouldShowWorkflowInboxLink,
  validateClarificationAnswers,
  validateCreatePlanForm,
  validateDesignDecision,
  type ClarificationQuestion,
  type WorkflowPlanDetail,
  type WorkflowPlanSummary,
  type WorkflowState,
} from '../../frontend/js/lib/workflow-inbox-state';

function makeSummary(overrides: Partial<WorkflowPlanSummary> = {}): WorkflowPlanSummary {
  return {
    id: 'plan-1',
    title: 'Add lane isolation',
    workflowState: 'CREATED',
    hitlPolicy: 'TIERED',
    executionEngine: 'STATE_MACHINE',
    designRequired: false,
    updatedAt: 1000,
    createdAt: 900,
    ...overrides,
  };
}

function makeDetail(overrides: Partial<WorkflowPlanDetail> = {}): WorkflowPlanDetail {
  return {
    id: 'plan-1',
    title: 'Add lane isolation',
    requirementText: 'Support multi-repo lanes',
    workflowState: 'CLARIFYING',
    hitlPolicy: 'TIERED',
    executionEngine: 'STATE_MACHINE',
    version: 1,
    designRequired: true,
    artifacts: [],
    units: [],
    lane: null,
    conflictWarnings: [],
    availableActions: [],
    lastEventSeq: 1,
    updatedAt: 1000,
    createdAt: 900,
    ...overrides,
  };
}

async function readSource(relativePath: string): Promise<string> {
  return readFile(new URL(`../../${relativePath}`, import.meta.url), 'utf8');
}

describe('workflow-inbox-state', () => {
  it('maps every workflow state into the 4 inbox buckets', () => {
    const cases: Array<[WorkflowState, string]> = [
      ['WAITING_CLARIFICATION', 'ACTION_REQUIRED'],
      ['WAITING_DESIGN_APPROVAL', 'ACTION_REQUIRED'],
      ['NEEDS_INTERVENTION', 'ACTION_REQUIRED'],
      ['CREATED', 'RUNNING'],
      ['CLARIFYING', 'RUNNING'],
      ['RESEARCHING', 'RUNNING'],
      ['DESIGNING', 'RUNNING'],
      ['DESIGN_VERIFYING', 'RUNNING'],
      ['SPLITTING_TASKS', 'RUNNING'],
      ['PROVISIONING_LANE', 'RUNNING'],
      ['EXECUTING_UNITS', 'RUNNING'],
      ['TESTING_VERIFYING', 'RUNNING'],
      ['REPORTING', 'RUNNING'],
      ['READY_FOR_REVIEW', 'REVIEW'],
      ['COMPLETED', 'ARCHIVED'],
      ['CANCELLED', 'ARCHIVED'],
      ['FAILED', 'ARCHIVED'],
    ];

    for (const [state, expected] of cases) {
      expect(classifyWorkflowBucket(state)).toBe(expected);
    }
  });

  it('computes 4-bucket counts, topbar badge count, and sorted bucket filtering', () => {
    const items: WorkflowPlanSummary[] = [
      makeSummary({ id: 'p1', workflowState: 'WAITING_CLARIFICATION', updatedAt: 10 }),
      makeSummary({ id: 'p2', workflowState: 'READY_FOR_REVIEW', updatedAt: 40 }),
      makeSummary({ id: 'p3', workflowState: 'EXECUTING_UNITS', updatedAt: 30 }),
      makeSummary({ id: 'p4', workflowState: 'COMPLETED', updatedAt: 20 }),
      makeSummary({ id: 'p5', workflowState: 'NEEDS_INTERVENTION', updatedAt: 50 }),
    ];

    const counts = computeBucketCounts(items);
    expect(counts).toEqual({
      actionRequired: 2,
      running: 1,
      review: 1,
      archived: 1,
    });
    expect(computeInboxBadgeCount(counts)).toBe(3);

    expect(filterPlansByBucket(items, 'ALL').map((i) => i.id)).toEqual(['p5', 'p2', 'p3', 'p4', 'p1']);
    expect(filterPlansByBucket(items, 'ACTION_REQUIRED').map((i) => i.id)).toEqual(['p5', 'p1']);
    expect(filterPlansByBucket(items, 'REVIEW').map((i) => i.id)).toEqual(['p2']);
  });

  it('calculates stage progress bar for normal, exempt, intervention, and completed plans', () => {
    const waitingDesign = buildStageProgress('WAITING_DESIGN_APPROVAL', true);
    expect(waitingDesign.steps.find((s) => s.key === 'clarify')?.status).toBe('completed');
    expect(waitingDesign.steps.find((s) => s.key === 'research')?.status).toBe('completed');
    expect(waitingDesign.steps.find((s) => s.key === 'design')?.status).toBe('waiting');
    expect(waitingDesign.steps.find((s) => s.key === 'lane')?.status).toBe('pending');
    expect(waitingDesign.currentStageKey).toBe('design');

    const exemptExec = buildStageProgress('EXECUTING_UNITS', false);
    expect(exemptExec.steps.find((s) => s.key === 'design')?.status).toBe('skipped');
    expect(exemptExec.steps.find((s) => s.key === 'split')?.status).toBe('completed');
    expect(exemptExec.steps.find((s) => s.key === 'lane')?.status).toBe('completed');
    expect(exemptExec.steps.find((s) => s.key === 'code')?.status).toBe('active');

    const completed = buildStageProgress('COMPLETED', true);
    expect(completed.percent).toBe(100);
    expect(completed.steps.every((s) => s.status === 'completed')).toBe(true);

    const intervention = buildStageProgress('NEEDS_INTERVENTION', true);
    expect(intervention.steps.some((s) => s.status === 'intervention')).toBe(true);
  });

  it('validates clarification Q&A answers strictly', () => {
    const questions: ClarificationQuestion[] = [
      { id: 'q1', prompt: '选择合入策略', required: true, options: ['KEEP_BRANCH', 'MERGE_TO_BASE'] },
      { id: 'q2', prompt: '补充说明', required: false },
    ];

    const missing = validateClarificationAnswers(questions, { q1: { selectedOption: '', freeText: '   ' } });
    expect(missing.valid).toBe(false);
    expect(missing.errors.q1).toBeTruthy();

    const valid = validateClarificationAnswers(questions, {
      q1: { selectedOption: 'KEEP_BRANCH', freeText: '' },
      q2: { selectedOption: '', freeText: '只做本地验证' },
    });
    expect(valid.valid).toBe(true);
    expect(valid.payload).toEqual([
      { questionId: 'q1', selectedOption: 'KEEP_BRANCH' },
      { questionId: 'q2', freeText: '只做本地验证' },
    ]);
  });

  it('normalizes questionId-only clarification questions and validates them cleanly', () => {
    const normalized = normalizeClarificationQuestions([
      { questionId: 'q-format', prompt: '默认输出格式？', options: ['JSON', '表格'], required: true },
      { id: 'q-explicit', questionId: 'q-ignored', prompt: '其他说明', required: false },
    ]);
    expect(normalized).toEqual([
      { id: 'q-format', prompt: '默认输出格式？', options: ['JSON', '表格'], required: true, allowFreeText: undefined },
      { id: 'q-explicit', prompt: '其他说明', options: undefined, required: false, allowFreeText: undefined },
    ]);

    const res = validateClarificationAnswers(normalized, {
      'q-format': { selectedOption: 'JSON' },
    });
    expect(res.valid).toBe(true);
    expect(res.payload).toEqual([{ questionId: 'q-format', selectedOption: 'JSON' }]);
  });

  it('validates create-task form and design approval/reject decisions', () => {
    expect(validateCreatePlanForm({ title: '', requirementText: '' }).valid).toBe(false);
    expect(validateCreatePlanForm({ title: 'a'.repeat(121), requirementText: 'ok' }).valid).toBe(false);
    expect(validateCreatePlanForm({ title: 'ok', requirementText: 'x'.repeat(8001) }).valid).toBe(false);
    expect(validateCreatePlanForm({ title: 'Parallel task', requirementText: 'Do X' }).valid).toBe(true);

    expect(validateDesignDecision('reject', '   ').valid).toBe(false);
    expect(validateDesignDecision('reject', 'a'.repeat(1001)).valid).toBe(false);
    expect(validateDesignDecision('reject', 'Missing rollback plan').valid).toBe(true);
    expect(validateDesignDecision('approve', '').valid).toBe(true);
  });

  it('groups task units into DAG stages with blockedBy derivation', () => {
    const groups = groupTaskUnitsByStage([
      { unitId: 'u1', title: 'Domain', dependsOn: [], status: 'SUCCEEDED', fileScope: ['domain/'] },
      { unitId: 'u2', title: 'Infra', dependsOn: ['u1'], status: 'RUNNING', fileScope: ['infra/'] },
      { unitId: 'u3', title: 'API', dependsOn: ['u1'], status: 'PENDING', fileScope: ['api/'] },
      { unitId: 'u4', title: 'Verify', dependsOn: ['u2', 'u3'], status: 'PENDING', fileScope: [] },
    ]);

    expect(groups).toHaveLength(3);
    expect(groups[0].mode).toBe('SERIAL');
    expect(groups[1].mode).toBe('PARALLEL');
    expect(groups[1].units.map((u) => u.unit.unitId)).toEqual(['u2', 'u3']);
    expect(groups[2].units[0].blockedBy).toEqual(['u2', 'u3']);
  });

  it('tracks Last-Event-ID cursor and deduplicates replayed SSE events', () => {
    const tracker = createCursorTracker(2);
    expect(tracker.lastSeq).toBe(2);
    expect(tracker.shouldApply('1')).toBe(false);
    expect(tracker.shouldApply('2')).toBe(false);
    expect(tracker.shouldApply('3')).toBe(true);
    tracker.advance('5');
    expect(tracker.lastSeq).toBe(5);
    expect(tracker.shouldApply('4')).toBe(false);
    expect(tracker.shouldApply('6')).toBe(true);
  });

  it('reduces all 8 workflow SSE events with cursor deduplication', () => {
    const tracker = createCursorTracker(1);
    let detail = makeDetail({ lastEventSeq: 1 });

    // Stale replay (seq=1) is ignored
    const stale = parseWorkflowSseEvent('workflow_state_changed', JSON.stringify({
      planId: 'plan-1',
      seq: 1,
      workflowState: 'RESEARCHING',
      timestamp: 1001,
      detail: {},
    }));
    const staleRes = reduceWorkflowDetailEvent(detail, stale!, tracker);
    expect(staleRes.applied).toBe(false);
    expect(staleRes.detail.workflowState).toBe('CLARIFYING');

    // Clarification requested (seq=2)
    const clarifyEv = parseWorkflowSseEvent('workflow_clarification_requested', JSON.stringify({
      planId: 'plan-1',
      seq: 2,
      workflowState: 'WAITING_CLARIFICATION',
      timestamp: 1002,
      detail: {
        questions: [{ id: 'q1', prompt: 'Pick option', required: true, options: ['A', 'B'] }],
      },
    }));
    const r2 = reduceWorkflowDetailEvent(detail, clarifyEv!, tracker);
    expect(r2.applied).toBe(true);
    expect(r2.detail.workflowState).toBe('WAITING_CLARIFICATION');
    expect(r2.detail.clarification?.questions).toHaveLength(1);
    detail = r2.detail;

    // Design ready with conflict warnings (seq=3)
    const designEv = parseWorkflowSseEvent('workflow_design_ready', JSON.stringify({
      planId: 'plan-1',
      seq: 3,
      workflowState: 'WAITING_DESIGN_APPROVAL',
      timestamp: 1003,
      detail: {
        conflictWarnings: ['src/App.java overlaps lane vv-demo'],
      },
    }));
    detail = reduceWorkflowDetailEvent(detail, designEv!, tracker).detail;
    expect(detail.workflowState).toBe('WAITING_DESIGN_APPROVAL');
    expect(detail.conflictWarnings).toEqual(['src/App.java overlaps lane vv-demo']);

    // Lane provisioned (seq=4)
    const laneEv = parseWorkflowSseEvent('workflow_lane_provisioned', JSON.stringify({
      planId: 'plan-1',
      seq: 4,
      workflowState: 'EXECUTING_UNITS',
      timestamp: 1004,
      detail: {
        lane: {
          laneId: 'lane-9',
          planId: 'plan-1',
          slot: 2,
          vibeTag: 'vv-demo',
          status: 'ACTIVE',
          allocatedPorts: { api: 8020 },
        },
      },
    }));
    detail = reduceWorkflowDetailEvent(detail, laneEv!, tracker).detail;
    expect(detail.lane?.slot).toBe(2);
    expect(detail.lane?.vibeTag).toBe('vv-demo');

    // Unit updated (seq=5)
    const unitEv = parseWorkflowSseEvent('workflow_unit_updated', JSON.stringify({
      planId: 'plan-1',
      seq: 5,
      workflowState: 'EXECUTING_UNITS',
      timestamp: 1005,
      detail: {
        unitId: 'u1',
        title: 'Write service',
        status: 'SUCCEEDED',
        dependsOn: [],
        fileScope: ['src/'],
      },
    }));
    detail = reduceWorkflowDetailEvent(detail, unitEv!, tracker).detail;
    expect(detail.units).toHaveLength(1);
    expect(detail.units[0].status).toBe('SUCCEEDED');

    // Verification updated (seq=6)
    const verEv = parseWorkflowSseEvent('workflow_verification_updated', JSON.stringify({
      planId: 'plan-1',
      seq: 6,
      workflowState: 'TESTING_VERIFYING',
      timestamp: 1006,
      detail: { tier: 'L0', exitCode: 0, summary: 'All green' },
    }));
    detail = reduceWorkflowDetailEvent(detail, verEv!, tracker).detail;
    expect(detail.workflowState).toBe('TESTING_VERIFYING');

    // Report ready (seq=7)
    const repEv = parseWorkflowSseEvent('workflow_report_ready', JSON.stringify({
      planId: 'plan-1',
      seq: 7,
      workflowState: 'READY_FOR_REVIEW',
      timestamp: 1007,
      detail: { reportPath: 'artifacts/report.md', sha256: 'abc123' },
    }));
    detail = reduceWorkflowDetailEvent(detail, repEv!, tracker).detail;
    expect(detail.workflowState).toBe('READY_FOR_REVIEW');
    expect(detail.artifacts.some((a) => a.path === 'artifacts/report.md')).toBe(true);
    expect(tracker.lastSeq).toBe(7);

    // Inbox summary updated
    const inboxTracker = createInboxCursorTracker();
    const inboxEv = parseWorkflowSseEvent('inbox_summary_updated', JSON.stringify({
      planId: 'plan-1',
      seq: 1,
      workflowState: 'READY_FOR_REVIEW',
      timestamp: 1008,
      detail: {
        counts: { actionRequired: 1, running: 2, review: 1, archived: 3 },
      },
    }));
    const inboxState = reduceWorkflowInboxEvent(
      { counts: { actionRequired: 0, running: 0, review: 0, archived: 0 }, items: [makeSummary()] },
      inboxEv!,
      inboxTracker,
    );
    expect(inboxState.counts).toEqual({ actionRequired: 1, running: 2, review: 1, archived: 3 });
    expect(inboxState.items[0].workflowState).toBe('READY_FOR_REVIEW');
  });

  it('deduplicates inbox SSE events per plan so interleaved low seq on plan B is not dropped', () => {
    const tracker = createInboxCursorTracker();
    let inbox = {
      counts: { actionRequired: 0, running: 2, review: 0, archived: 0 },
      items: [
        makeSummary({ id: 'plan-A', workflowState: 'EXECUTING_UNITS', updatedAt: 100 }),
        makeSummary({ id: 'plan-B', workflowState: 'CLARIFYING', updatedAt: 90 }),
      ],
    };

    const planASeq5 = parseWorkflowSseEvent('workflow_state_changed', JSON.stringify({
      planId: 'plan-A',
      seq: 5,
      workflowState: 'READY_FOR_REVIEW',
      timestamp: 200,
      detail: {},
    }))!;
    inbox = reduceWorkflowInboxEvent(inbox, planASeq5, tracker);
    expect(inbox.items.find((i) => i.id === 'plan-A')?.workflowState).toBe('READY_FOR_REVIEW');

    // Plan B emits seq=1 (< plan-A's seq=5); MUST still be applied!
    const planBSeq1 = parseWorkflowSseEvent('workflow_clarification_requested', JSON.stringify({
      planId: 'plan-B',
      seq: 1,
      workflowState: 'WAITING_CLARIFICATION',
      timestamp: 210,
      detail: {},
    }))!;
    inbox = reduceWorkflowInboxEvent(inbox, planBSeq1, tracker);
    expect(inbox.items.find((i) => i.id === 'plan-B')?.workflowState).toBe('WAITING_CLARIFICATION');
    expect(inbox.counts).toEqual({ actionRequired: 1, running: 0, review: 1, archived: 0 });

    // Stale replay for plan-A (seq=4 <= 5) MUST be ignored
    const planASeq4 = parseWorkflowSseEvent('workflow_state_changed', JSON.stringify({
      planId: 'plan-A',
      seq: 4,
      workflowState: 'CLARIFYING',
      timestamp: 220,
      detail: {},
    }))!;
    inbox = reduceWorkflowInboxEvent(inbox, planASeq4, tracker);
    expect(inbox.items.find((i) => i.id === 'plan-A')?.workflowState).toBe('READY_FOR_REVIEW');

    // Stale replay for plan-B (seq=1 <= 1) MUST be ignored
    const planBSeq1Dup = parseWorkflowSseEvent('workflow_state_changed', JSON.stringify({
      planId: 'plan-B',
      seq: 1,
      workflowState: 'RESEARCHING',
      timestamp: 230,
      detail: {},
    }))!;
    inbox = reduceWorkflowInboxEvent(inbox, planBSeq1Dup, tracker);
    expect(inbox.items.find((i) => i.id === 'plan-B')?.workflowState).toBe('WAITING_CLARIFICATION');
  });

  it('determines chat plan card link visibility without changing LEGACY_MCP behavior', () => {
    expect(shouldShowWorkflowInboxLink({ parentRunId: 'r1' })).toBe(false);
    expect(shouldShowWorkflowInboxLink({ parentRunId: 'r1', executionEngine: 'LEGACY_MCP' })).toBe(false);
    expect(shouldShowWorkflowInboxLink({
      parentRunId: 'r1',
      id: 'plan-123',
      executionEngine: 'STATE_MACHINE',
    })).toBe(true);
    expect(buildWorkflowPlanHref({
      parentRunId: 'r1',
      id: 'plan-123',
      executionEngine: 'STATE_MACHINE',
    })).toBe('/workflows.html?planId=plan-123');
  });

  it('satisfies OQ-1, OQ-2, topbar badge, and page wiring contracts', async () => {
    const [html, entry, page, actionCards, app, card] = await Promise.all([
      readSource('frontend/workflows.html'),
      readSource('frontend/js/pages/workflows.js'),
      readSource('frontend/js/pages/Workflows.vue'),
      readSource('frontend/js/components/workflows/WorkflowActionCards.vue'),
      readSource('frontend/js/App.vue'),
      readSource('frontend/js/components/conversation/OrchestrationPlanCard.vue'),
    ]);

    expect(html).toContain('/js/pages/workflows.js');
    expect(entry).toContain("import Workflows from './Workflows.vue'");
    expect(page).toContain(":data-test=\"'bucket-tab-' + tab.key\"");
    expect(page).toContain("key: 'ACTION_REQUIRED'");
    expect(page).toContain("key: 'RUNNING'");
    expect(page).toContain("key: 'REVIEW'");
    expect(page).toContain("key: 'ARCHIVED'");

    // OQ-1: KEEP_BRANCH default primary + MERGE_TO_BASE explicit confirm warning no git push + REWORK
    expect(actionCards).toContain('data-test="complete-keep-branch-btn"');
    expect(actionCards).toContain('data-test="complete-merge-btn"');
    expect(actionCards).toContain('data-test="complete-rework-btn"');
    expect(actionCards).toContain('git push');

    // OQ-2: strong warning banner + optional waitForConflictLanes checkbox default unchecked
    expect(actionCards).toContain('data-test="conflict-warnings-banner"');
    expect(actionCards).toContain('data-test="wait-for-conflict-lanes-checkbox"');
    expect(actionCards).toContain('waitForConflictLanes = ref(false)');

    // Topbar link + graceful degradation badge
    expect(app).toContain('data-test="topbar-workflows-link"');
    expect(app).toContain('data-test="topbar-workflows-badge"');
    expect(app).toContain('workflowsAvailable');

    // OrchestrationPlanCard optional link
    expect(card).toContain('data-test="plan-open-workflow-link"');
    expect(card).toContain('shouldShowWorkflowInboxLink');
  });
});
