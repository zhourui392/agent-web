<!--
  ConversationTimeline — 统一对话时间线

  提供消息列表的统一布局，支持空状态、加载更早消息和新输出提示 slot。
  当前活动 Run 表现为 Timeline 末尾的一条流式 ASSISTANT 消息。

  负责消息列表与滚动。

  @author alex
  @since 2026-08-04
-->
<template>
  <div ref="container" class="conversation-timeline" @scroll="onScroll">
    <!-- 加载更早消息 -->
    <div v-if="$slots['load-older']" class="conversation-load-older">
      <slot name="load-older" />
    </div>
    <!-- 空状态 -->
    <div v-if="messages.length === 0 && $slots.empty" class="conversation-empty">
      <slot name="empty" />
    </div>
    <!-- 消息列表 -->
    <ConversationMessage
      v-for="msg in messages"
      :key="msg.messageKey"
      :view="msg"
      :busy-delegation-actions="busyDelegationActions"
      :busy-plan-actions="busyPlanActions"
      :busy-plan-step-key="busyPlanStepKey"
      :is-run-active="Boolean(isRunActive)"
      :default-workspace-root="defaultWorkspaceRoot"
      :created-workflows-by-client-request-id="createdWorkflowsByClientRequestId"
      :busy-workflow-draft-ids="busyWorkflowDraftIds"
      :workflow-draft-errors="workflowDraftErrors"
      @open-document="ref => $emit('open-document', ref)"
      @stop-sub-agent="id => $emit('stop-sub-agent', id)"
      @stop-delegation="payload => $emit('stop-delegation', payload)"
      @integrate-delegation="payload => $emit('integrate-delegation', payload)"
      @cleanup-delegation="payload => $emit('cleanup-delegation', payload)"
      @approve-plan="payload => $emit('approve-plan', payload)"
      @reject-plan="payload => $emit('reject-plan', payload)"
      @approve-plan-step="payload => $emit('approve-plan-step', payload)"
      @reject-plan-step="payload => $emit('reject-plan-step', payload)"
      @retry-plan-step="payload => $emit('retry-plan-step', payload)"
      @resume-plan="payload => $emit('resume-plan', payload)"
      @inspect-delegation-diff="payload => $emit('inspect-delegation-diff', payload)"
      @preview-artifact="payload => $emit('preview-artifact', payload)"
      @confirm-workflow-draft="draft => $emit('confirm-workflow-draft', draft)"
    >
      <template v-if="$slots['message-actions']" #actions="{ view }">
        <slot name="message-actions" :view="view" />
      </template>
    </ConversationMessage>
    <!-- 新输出提示 -->
    <div v-if="$slots['new-output']" class="conversation-new-output-hint">
      <slot name="new-output" />
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref } from 'vue';
import ConversationMessage from './ConversationMessage.vue';
import type { ConversationMessageView } from '../../lib/conversation-message-view.js';
import type { WorkflowDraftCardData } from '../../lib/workflow-draft-card.js';
import type { WorkflowState } from '../../lib/workflow-inbox-state.js';

const props = defineProps<{
  messages: ReadonlyArray<ConversationMessageView>;
  busyDelegationActions?: Record<string, boolean>;
  busyPlanActions?: Record<string, 'approve' | 'reject' | 'resume' | ''>;
  busyPlanStepKey?: string;
  isRunActive?: boolean;
  defaultWorkspaceRoot?: string;
  createdWorkflowsByClientRequestId?: Record<string, { id: string; workflowState: WorkflowState }>;
  busyWorkflowDraftIds?: Record<string, boolean>;
  workflowDraftErrors?: Record<string, string>;
}>();

const emit = defineEmits<{
  (e: 'scroll-to-bottom'): void;
  (e: 'open-document', ref: { repositoryKey: string; relativePath: string }): void;
  (e: 'stop-sub-agent', invocationId?: string): void;
  (e: 'stop-delegation', payload: { runId: string; delegationId: string }): void;
  (e: 'integrate-delegation', payload: { runId: string; delegationId: string }): void;
  (e: 'cleanup-delegation', payload: { runId: string; delegationId: string; discard: boolean }): void;
  (e: 'approve-plan', payload: { runId: string; comment: string }): void;
  (e: 'reject-plan', payload: { runId: string; comment: string }): void;
  (e: 'approve-plan-step', payload: { runId: string; stepId: string; comment: string }): void;
  (e: 'reject-plan-step', payload: { runId: string; stepId: string; comment: string }): void;
  (e: 'retry-plan-step', payload: { runId: string; stepId: string }): void;
  (e: 'resume-plan', payload: { runId: string }): void;
  (e: 'inspect-delegation-diff', payload: { runId: string; delegationId: string }): void;
  (e: 'preview-artifact', payload: { runId: string; path: string; delegationId?: string }): void;
  (e: 'confirm-workflow-draft', draft: WorkflowDraftCardData): void;
}>();

const container = ref<HTMLElement | null>(null);

function onScroll() {
  if (!container.value) return;
  const el = container.value;
  const nearBottom = el.scrollHeight - el.scrollTop - el.clientHeight < 80;
  if (nearBottom) emit('scroll-to-bottom');
}

defineExpose({
  scrollToBottom() {
    if (container.value) container.value.scrollTop = container.value.scrollHeight;
  },
  isNearBottom(): boolean {
    if (!container.value) return true;
    const el = container.value;
    return el.scrollHeight - el.scrollTop - el.clientHeight < 80;
  },
});
</script>
