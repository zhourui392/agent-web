<!--
  ConversationMessage — 共享消息渲染组件

  渲染 USER / ASSISTANT / SYSTEM / ERROR 四种角色消息，
  支持 text / tool / file_change / mcp_tool_call / test_progress / sub_agent segment。
  通过 header 和 actions slot 扩展领域专属内容。

  只消费 ConversationMessageView 合同。

  @author alex
  @since 2026-08-04
-->
<template>
  <div class="conversation-message">
    <!-- 用户消息 -->
    <div v-if="view.role === 'USER'" class="user-row">
      <slot name="actions" :view="view" />
      <div class="message-user">
        <div v-if="view.bodyText" class="message-user-text">{{ view.bodyText }}</div>
        <div v-if="view.images && view.images.length" class="message-image-grid">
          <el-image
            v-for="(img, ii) in view.images"
            :key="ii"
            :src="imageUrl(img)"
            :preview-src-list="view.images.map(imageUrl)"
            :initial-index="ii"
            fit="cover"
            hide-on-click-modal
            preview-teleported
            class="chat-image"
          >
            <template #error>
              <div class="chat-image-broken">图片不可用</div>
            </template>
          </el-image>
        </div>
      </div>
    </div>
    <!-- Agent 消息 -->
    <div v-else-if="view.role === 'ASSISTANT'">
      <div class="message-agent">
        <div class="agent-msg-header">
          <span class="agent-msg-avatar" aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
              <path d="M12 3l8 4.5v9L12 21l-8-4.5v-9L12 3z" />
              <path d="M12 12l8-4.5M12 12v9M12 12L4 7.5" />
            </svg>
          </span>
          <span>Assistant</span>
          <span v-if="view.streaming" class="agent-msg-streaming-pill">
            <span class="agent-msg-streaming-dot"></span>
            输出中
          </span>
        </div>
        <slot name="header" :view="view" />
        <RecallCard v-if="view.recall" :recall="view.recall" />
        <template v-for="(seg, si) in view.segments" :key="messageKey + '-' + si">
          <template v-if="seg.type === 'text'">
            <template v-for="part in splitDraftParts(seg.content, messageKey + '-' + si)" :key="part.key">
              <div v-if="part.type === 'text'" class="text-segment-wrap">
                <button class="copy-btn" type="button" title="复制 Markdown" @click="copySegment(part.content)">
                  <el-icon><copy-document /></el-icon>
                  <span>复制</span>
                </button>
                <div
                  class="text-segment md-body"
                  v-html="renderMarkdown(part.content)"
                  @click="handleMarkdownAction"
                  @keydown="handleMarkdownAction"
                ></div>
              </div>
              <WorkflowDraftCard
                v-else
                :draft="part.draft"
                :default-workspace-root="defaultWorkspaceRoot"
                :created-plan="createdWorkflowFor(part.draft.clientRequestId)"
                :submitting="isDraftBusy(part.draft.clientRequestId)"
                :streaming="Boolean(view.streaming)"
                :error-message="draftErrorFor(part.draft.clientRequestId)"
                @confirm="payload => $emit('confirm-workflow-draft', payload)"
              />
            </template>
          </template>
          <ToolBlock
            v-else-if="seg.type === 'tool' || seg.type === 'mcp_tool_call'"
            :segment="toToolSegment(seg)"
            :expanded="isToolExpanded(si)"
            :status="seg.status"
            :duration-ms="seg.durationMs"
            :command-summary="seg.commandSummary"
            :output-summary="seg.outputSummary"
            :repository-key="seg.repositoryKey"
            :command-class="seg.commandClass"
            :exit-code="seg.exitCode"
            @toggle="toggleTool(si)"
          />
          <article
            v-else-if="seg.type === 'test_progress'"
            class="conversation-test-progress"
            data-test="conversation-test-event"
          >
            <header v-if="seg.suiteName || seg.testStatus || seg.repositoryKey">
              <span v-if="seg.repositoryKey">测试 · {{ seg.repositoryKey }}</span>
              <strong v-if="seg.suiteName">{{ seg.suiteName }}</strong>
              <span v-if="seg.testStatus">{{ seg.testStatus }}</span>
            </header>
            <p v-if="seg.summary">{{ seg.summary }}</p>
          </article>
          <article
            v-else-if="seg.type === 'sub_agent'"
            class="conversation-sub-agent"
            data-test="chat-sub-agent"
          >
            <header>
              <div>
                <strong>{{ seg.displayName }}</strong>
                <small>@{{ seg.mentionName }} · v{{ seg.revision }}</small>
              </div>
              <el-tag size="small" :type="subAgentStatusType(seg.status)">
                {{ seg.status || 'RUNNING' }}
              </el-tag>
              <el-button
                v-if="isSubAgentActive(seg.status)"
                link
                type="danger"
                @click="$emit('stop-sub-agent', seg.invocationId)"
              >
                停止
              </el-button>
            </header>
            <pre>{{ seg.content || '等待子 agent 输出…' }}</pre>
            <el-alert
              v-if="seg.publicError"
              type="error"
              :closable="false"
              :title="seg.publicError"
            />
          </article>
        </template>
        <OrchestrationPlanCard
          v-if="view.orchestrationPlan"
          :plan="view.orchestrationPlan"
          :delegations="view.delegations || []"
          :busy-action="busyPlanActionFor(view.orchestrationPlan.parentRunId)"
          :busy-step-key="busyPlanStepKey"
          :is-run-active="Boolean(isRunActive)"
          @approve-plan="payload => $emit('approve-plan', payload)"
          @reject-plan="payload => $emit('reject-plan', payload)"
          @approve-plan-step="payload => $emit('approve-plan-step', payload)"
          @reject-plan-step="payload => $emit('reject-plan-step', payload)"
          @retry-plan-step="payload => $emit('retry-plan-step', payload)"
          @resume-plan="payload => $emit('resume-plan', payload)"
          @preview-artifact="payload => $emit('preview-artifact', payload)"
        />
        <DelegationCardList
          v-if="view.delegations && view.delegations.length"
          :delegations="view.delegations"
          :busy-actions="busyDelegationActions"
          @stop-delegation="payload => $emit('stop-delegation', payload)"
          @integrate-delegation="payload => $emit('integrate-delegation', payload)"
          @cleanup-delegation="payload => $emit('cleanup-delegation', payload)"
          @inspect-delegation-diff="payload => $emit('inspect-delegation-diff', payload)"
          @preview-artifact="payload => $emit('preview-artifact', payload)"
        />
        <!-- 相关文件折叠区（合并 file_change 段 + documentReferences） -->
        <div v-if="fileReferences.length" class="conversation-file-references">
          <div
            class="conversation-file-references-header"
            data-test="conversation-file-references-toggle"
            role="button"
            tabindex="0"
            @click="filesExpanded = !filesExpanded"
            @keydown.enter="filesExpanded = !filesExpanded"
          >
            <span class="conversation-file-references-arrow" :class="{ expanded: filesExpanded }">
              <el-icon><arrow-right /></el-icon>
            </span>
            <el-icon><document /></el-icon>
            <span>相关文件 ({{ fileReferences.length }})</span>
            <small class="conversation-file-references-hint">{{ filesExpanded ? '点击收起' : '点击展开' }}</small>
          </div>
          <div v-if="filesExpanded" class="conversation-file-references-list">
            <article
              v-for="ref in fileReferences"
              :key="ref.repositoryKey + '/' + ref.relativePath"
              class="conversation-file-change"
              :data-test="fileChangeDataTest"
              role="button"
              tabindex="0"
              @click="$emit('open-document', { repositoryKey: ref.repositoryKey, relativePath: ref.relativePath })"
            >
              <span class="conversation-file-badge" :class="fileChangeBadgeClass(ref.changeType)">
                {{ fileChangeBadge(ref.changeType) }}
              </span>
              <span class="conversation-file-repo">{{ ref.repositoryKey }}/</span>
              <span class="conversation-file-path">{{ ref.relativePath }}</span>
              <small class="conversation-file-hint">点击查看</small>
            </article>
          </div>
        </div>
        <!-- 流式加载指示 -->
        <div v-if="view.streaming" class="loading-dots"><span></span><span></span><span></span></div>
        <slot name="actions" :view="view" />
      </div>
    </div>
    <!-- 系统消息 -->
    <div v-else-if="view.role === 'SYSTEM'">
      <div class="message-system">{{ view.bodyText }}</div>
    </div>
    <!-- 错误消息 -->
    <div v-else-if="view.role === 'ERROR'">
      <div class="message-error">{{ view.bodyText }}</div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { reactive, ref, computed } from 'vue';
import { ArrowRight, CopyDocument, Document } from '@element-plus/icons-vue';
import { renderMarkdown, imageUrl } from '../../lib/formatters.js';
import { copySegment } from '../../lib/clipboard.js';
import { handleMarkdownAction } from '../../lib/markdown-actions.js';
import RecallCard from '../RecallCard.vue';
import ToolBlock from '../ToolBlock.vue';
import DelegationCardList from './DelegationCardList.vue';
import OrchestrationPlanCard from './OrchestrationPlanCard.vue';
import WorkflowDraftCard from './WorkflowDraftCard.vue';
import {
  splitTextWithWorkflowDrafts,
  type WorkflowDraftCardData,
} from '../../lib/workflow-draft-card.js';
import type { WorkflowState } from '../../lib/workflow-inbox-state.js';
import type { ConversationMessageView, ConversationSegmentView } from '../../lib/conversation-message-view.js';

const props = defineProps<{
  view: ConversationMessageView;
  fileChangeDataTest?: string;
  busyDelegationActions?: Record<string, boolean>;
  busyPlanActions?: Record<string, 'approve' | 'reject' | 'resume' | ''>;
  busyPlanStepKey?: string;
  isRunActive?: boolean;
  defaultWorkspaceRoot?: string;
  createdWorkflowsByClientRequestId?: Record<string, { id: string; workflowState: WorkflowState }>;
  busyWorkflowDraftIds?: Record<string, boolean>;
  workflowDraftErrors?: Record<string, string>;
}>();

defineEmits<{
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

function splitDraftParts(content: string, keyPrefix: string) {
  return splitTextWithWorkflowDrafts(content, keyPrefix);
}

function createdWorkflowFor(clientRequestId: string) {
  return props.createdWorkflowsByClientRequestId?.[clientRequestId] ?? null;
}

function isDraftBusy(clientRequestId: string): boolean {
  return Boolean(props.busyWorkflowDraftIds?.[clientRequestId]);
}

function draftErrorFor(clientRequestId: string): string {
  return props.workflowDraftErrors?.[clientRequestId] || '';
}

function busyPlanActionFor(runId: string): 'approve' | 'reject' | 'resume' | '' {
  return props.busyPlanActions?.[runId] || '';
}

const messageKey = props.view.messageKey;
const toolStates: Record<string, boolean> = reactive({});

function isToolExpanded(segIndex: number): boolean {
  const key = String(segIndex);
  return key in toolStates ? toolStates[key] : false;
}

function toggleTool(segIndex: number): void {
  const key = String(segIndex);
  toolStates[key] = !(toolStates[key] === true);
}

function toToolSegment(seg: ConversationSegmentView) {
  return {
    type: seg.type,
    name: seg.toolName || seg.type,
    content: seg.content || '',
  };
}

function fileChangeBadge(changeType?: string): string {
  switch (changeType) {
    case 'CREATE': return 'A';
    case 'DELETE': return 'D';
    default: return 'M';
  }
}

function fileChangeBadgeClass(changeType?: string): string {
  switch (changeType) {
    case 'CREATE': return 'is-create';
    case 'DELETE': return 'is-delete';
    default: return '';
  }
}

function isSubAgentActive(status?: string): boolean {
  return ['PENDING', 'RUNNING', 'CANCEL_REQUESTED'].includes(status || '');
}

function subAgentStatusType(status?: string): 'success' | 'danger' | 'info' | 'warning' {
  if (status === 'SUCCEEDED') return 'success';
  if (status === 'FAILED' || status === 'INTERRUPTED') return 'danger';
  if (status === 'CANCELLED') return 'info';
  return 'warning';
}

interface FileReferenceEntry {
  repositoryKey: string;
  relativePath: string;
  changeType?: string;
}

const fileReferences = computed<FileReferenceEntry[]>(() => {
  const seen = new Set<string>();
  const refs: FileReferenceEntry[] = [];
  for (const seg of props.view.segments) {
    if (seg.type !== 'file_change' || !seg.repositoryKey) continue;
    const id = seg.repositoryKey + '\u0000' + (seg.relativePath || '');
    if (seen.has(id)) continue;
    seen.add(id);
    refs.push({ repositoryKey: seg.repositoryKey, relativePath: seg.relativePath || '', changeType: seg.changeType });
  }
  for (const ref of props.view.documentReferences) {
    const id = ref.repositoryKey + '\u0000' + ref.relativePath;
    if (seen.has(id)) continue;
    seen.add(id);
    refs.push({ repositoryKey: ref.repositoryKey, relativePath: ref.relativePath });
  }
  return refs;
});

const filesExpanded = ref(false);
</script>

<style scoped>
.conversation-sub-agent {
  margin: 10px 0;
  padding: 12px 14px;
  border: 1px solid var(--aw-border);
  border-radius: var(--aw-radius-md);
  background: var(--aw-bg-surface);
}
.conversation-sub-agent header {
  display: flex;
  align-items: center;
  gap: 10px;
}
.conversation-sub-agent header div {
  flex: 1;
  min-width: 0;
}
.conversation-sub-agent header strong {
  font-size: 13px;
  color: var(--aw-text-primary);
}
.conversation-sub-agent small {
  display: block;
  font-family: var(--aw-font-mono);
  font-size: 11px;
  color: var(--aw-text-tertiary);
}
.conversation-sub-agent pre {
  margin: 10px 0 0;
  padding: 10px 12px;
  border-radius: var(--aw-radius-xs);
  background: var(--aw-bg-subtle);
  border: 1px solid var(--aw-border-subtle);
  font-family: var(--aw-font-mono);
  font-size: 12px;
  line-height: 1.6;
  color: var(--aw-text-secondary);
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  max-height: 320px;
  overflow: auto;
}
</style>
