/**
 * 对话内并行任务草案解析与前端接线契约测试。
 *
 * @author alex
 * @since 2026-12-21
 */
import { readFile } from 'node:fs/promises';
import { describe, expect, it } from 'vitest';
import {
  buildCreateRequestFromDraft,
  hasWorkflowDraftBlock,
  normalizeWorkflowDraft,
  splitTextWithWorkflowDrafts,
} from '../../frontend/js/lib/workflow-draft-card.js';

describe('workflow-draft-card parser', () => {
  it('splits single and multiple fenced draft blocks with surrounding prose', () => {
    const text = [
      '建议拆分为两个并行任务：',
      '```workflow-plan-draft',
      JSON.stringify({
        clientRequestId: 'chat-draft-1',
        title: '订单导出异步化',
        requirement_text: '实现异步导出接口与重试',
        target_services: ['svc-order', 'svc-order', 'svc-web'],
        hitl_policy: 'auto',
        force_design: true,
        rationale: '跨前后端仓库',
      }),
      '```',
      '以及第二个任务：',
      '```workflow-plan-draft',
      JSON.stringify({
        title: '报表导出优化',
        requirementText: '补齐分页导出与压测',
      }),
      '```',
      '请点击卡片确认。',
    ].join('\n');

    expect(hasWorkflowDraftBlock(text)).toBe(true);
    const parts = splitTextWithWorkflowDrafts(text, 'msg-42-0');
    expect(parts.map((p) => p.type)).toEqual(['text', 'draft', 'text', 'draft', 'text']);

    const first = parts[1];
    expect(first.type).toBe('draft');
    if (first.type === 'draft') {
      expect(first.draft).toEqual({
        clientRequestId: 'chat-draft-1',
        title: '订单导出异步化',
        requirementText: '实现异步导出接口与重试',
        workspaceRoot: '',
        targetServices: ['svc-order', 'svc-web'],
        hitlPolicy: 'AUTO',
        forceDesign: true,
        rationale: '跨前后端仓库',
      });
    }

    const second = parts[3];
    expect(second.type).toBe('draft');
    if (second.type === 'draft') {
      expect(second.draft.clientRequestId).toBe('chat-draft-msg-42-0-1');
      expect(second.draft.hitlPolicy).toBe('TIERED');
      expect(second.draft.forceDesign).toBe(false);
    }
  });

  it('degrades gracefully on incomplete or malformed JSON during streaming', () => {
    const partial = '正在生成：\n```workflow-plan-draft\n{"title":"未完成';
    const malformed = '示例：\n```workflow-plan-draft\n{not json}\n```';

    expect(splitTextWithWorkflowDrafts(partial, 's1')).toEqual([
      { type: 'text', key: 's1-t0', content: partial },
    ]);
    expect(splitTextWithWorkflowDrafts(malformed, 's2')).toEqual([
      { type: 'text', key: 's2-t0', content: malformed },
    ]);
    expect(normalizeWorkflowDraft({ title: '缺少需求描述' }, 'fb')).toBeNull();
  });

  it('builds create request with fallback workspaceRoot and sourceSessionId', () => {
    const draft = normalizeWorkflowDraft({
      clientRequestId: 'chat-draft-abc',
      title: '测试任务',
      requirementText: '完整需求',
      targetServices: ['svc-a'],
      hitlPolicy: 'CONSERVATIVE',
      forceDesign: true,
    }, 'fallback');
    expect(draft).not.toBeNull();
    const req = buildCreateRequestFromDraft(draft!, '/repo/main', 'sess-9');
    expect(req).toEqual({
      clientRequestId: 'chat-draft-abc',
      title: '测试任务',
      requirementText: '完整需求',
      workspaceRoot: '/repo/main',
      targetServices: ['svc-a'],
      hitlPolicy: 'CONSERVATIVE',
      forceDesign: true,
      sourceSessionId: 'sess-9',
    });
  });

  it('wires draft card, confirmation API, badge refresh, and local flag', async () => {
    const [card, msg, chatPanel, app, localScript] = await Promise.all([
      readFile(new URL('../../frontend/js/components/conversation/WorkflowDraftCard.vue', import.meta.url), 'utf8'),
      readFile(new URL('../../frontend/js/components/conversation/ConversationMessage.vue', import.meta.url), 'utf8'),
      readFile(new URL('../../frontend/js/components/chat-panel.vue', import.meta.url), 'utf8'),
      readFile(new URL('../../frontend/js/App.vue', import.meta.url), 'utf8'),
      readFile(new URL('../../scripts/service-local.sh', import.meta.url), 'utf8'),
    ]);

    expect(card).toContain('data-test="workflow-draft-confirm-btn"');
    expect(card).toContain('data-test="workflow-draft-open-link"');
    expect(msg).toContain('splitTextWithWorkflowDrafts');
    expect(msg).toContain('<WorkflowDraftCard');
    expect(chatPanel).toContain('createWorkflowPlan(');
    expect(chatPanel).toContain("emit('workflow-created'");
    expect(app).toContain('@workflow-created="loadWorkflowsBadge"');
    expect(localScript).toContain('AGENT_ORCHESTRATION_STATE_MACHINE_ENABLED:=true');
  });
});
