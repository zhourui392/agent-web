<template>
  <div class="chat-container">
    <!-- 会话头条:有会话或消息时展示标题、状态、评价与分享 -->
    <div v-if="showHeaderBar" class="chat-header-bar">
      <div class="chat-header-title">
        <span class="chat-header-title-text" :title="displaySessionTitle">{{ displaySessionTitle }}</span>
        <el-tag v-if="agentLabel" size="small" effect="plain" type="info">{{ agentLabel }}</el-tag>
        <span v-if="sending" class="agent-msg-streaming-pill">
          <span class="agent-msg-streaming-dot"></span>
          运行中
        </span>
      </div>
      <div class="chat-header-actions">
        <div v-if="canFeedback" class="feedback-bar">
          <span class="feedback-label">分析评价</span>
          <button
            type="button"
            class="feedback-chip feedback-chip--correct"
            :class="{ active: feedback.rating === 'CORRECT' }"
            title="分析正确"
            @click="setRating('CORRECT')"
          >✓ 正确</button>
          <button
            type="button"
            class="feedback-chip feedback-chip--partial"
            :class="{ active: feedback.rating === 'PARTIALLY_CORRECT' }"
            title="分析部分正确"
            @click="setRating('PARTIALLY_CORRECT')"
          >~ 部分正确</button>
          <button
            type="button"
            class="feedback-chip feedback-chip--incorrect"
            :class="{ active: feedback.rating === 'INCORRECT' }"
            title="分析错误"
            @click="setRating('INCORRECT')"
          >✗ 错误</button>
          <el-button class="feedback-comment-btn" size="small" text type="primary" title="补充文字说明" @click="openFeedbackDialog">
            <el-icon><edit-pen /></el-icon>
            <span>{{ feedback.comment ? '说明·已填' : '补充说明' }}</span>
          </el-button>
        </div>
        <el-button v-if="canShare" size="small" text type="primary" title="分享会话" @click="shareSession">
          <el-icon><share /></el-icon>
          <span>分享</span>
        </el-button>
      </div>
    </div>

    <!-- 聊天消息区 + 悬浮回底按钮 -->
    <div class="chat-messages-stage">
      <div ref="chatContainer" class="chat-messages" @scroll="onMessagesScroll">
        <ConversationTimeline
          :messages="conversationMessages"
          :busy-delegation-actions="busyDelegationActions"
          :busy-plan-actions="busyPlanActions"
          :busy-plan-step-key="busyPlanStepKey"
          :is-run-active="sending"
          :default-workspace-root="workingDir"
          :created-workflows-by-client-request-id="createdWorkflowsByClientRequestId"
          :busy-workflow-draft-ids="busyWorkflowDraftIds"
          :workflow-draft-errors="workflowDraftErrors"
          @open-document="() => {}"
          @stop-sub-agent="stopSubAgent"
          @stop-delegation="stopDelegation"
          @integrate-delegation="integrateDelegation"
          @cleanup-delegation="cleanupDelegation"
          @approve-plan="approvePlan"
          @reject-plan="rejectPlan"
          @approve-plan-step="approvePlanStep"
          @reject-plan-step="rejectPlanStep"
          @retry-plan-step="retryPlanStep"
          @resume-plan="resumePlan"
          @inspect-delegation-diff="openDelegationDiff"
          @preview-artifact="openArtifactPreview"
          @confirm-workflow-draft="confirmWorkflowDraft"
        >
          <template #message-actions="{ view }">
            <button
              v-if="view.role === 'USER' && view.persistedMessageId != null"
              class="rewind-btn"
              type="button"
              title="从这里重开 (删除此条及之后, 清空 resumeId, 回填输入框)"
              @click="rewindByMessageId(view.persistedMessageId)"
            >
              <el-icon><refresh-left /></el-icon>
            </button>
          </template>
          <template #empty>
            <div class="welcome-stage">
              <div class="welcome-mark" aria-hidden="true">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M12 3l8 4.5v9L12 21l-8-4.5v-9L12 3z" />
                  <path d="M12 12l8-4.5M12 12v9M12 12L4 7.5" />
                </svg>
              </div>
              <h1 class="welcome-title">Agent 工程工作台</h1>
              <p class="welcome-subtitle">围绕代码库开展排障定位、变更评审、命令执行与方案设计。</p>
              <div class="welcome-context-pills">
                <span v-if="workingDir" class="welcome-pill" :title="workingDir">
                  <el-icon><folder-opened /></el-icon>
                  <span class="welcome-pill-text">{{ workingDirShort }}</span>
                </span>
                <span v-else class="welcome-pill is-warning">
                  <el-icon><warning-filled /></el-icon>
                  <span>请先在顶部选择工作目录</span>
                </span>
                <span v-if="agentLabel" class="welcome-pill">
                  <el-icon><cpu /></el-icon>
                  <span>{{ agentLabel }}</span>
                </span>
                <span v-if="currentBranch" class="welcome-pill">
                  <span class="welcome-pill-text">{{ currentBranch }}</span>
                </span>
              </div>
              <div class="welcome-prompt-grid">
                <button
                  v-for="item in quickPrompts"
                  :key="item.title"
                  type="button"
                  class="welcome-prompt-card"
                  :disabled="!workingDir || !runtimeAvailable"
                  @click="applyQuickPrompt(item.prompt)"
                >
                  <span class="welcome-prompt-head">
                    <el-icon><component :is="item.icon" /></el-icon>
                    <span>{{ item.title }}</span>
                  </span>
                  <span class="welcome-prompt-desc">{{ item.desc }}</span>
                </button>
              </div>
            </div>
          </template>
        </ConversationTimeline>
      </div>

      <button
        v-if="showScrollBottomBtn"
        type="button"
        class="scroll-bottom-btn"
        @click="scrollToBottom()"
      >
        <span v-if="sending" class="scroll-bottom-dot"></span>
        <el-icon><arrow-down /></el-icon>
        <span>{{ sending ? '有新输出' : '回到底部' }}</span>
      </button>
    </div>

    <!-- 输入区 -->
    <InputArea />

    <!-- 分析评价补充说明弹窗 -->
    <el-dialog v-model="feedbackDialogVisible" title="补充反馈说明" :width="isMobile ? '92%' : '460px'" append-to-body>
      <el-input
v-model="feedbackCommentDraft" type="textarea" :rows="5"
                maxlength="1000" show-word-limit
                placeholder="描述 AI 分析中哪里不准确、遗漏了什么，或其他改进建议（选填）"></el-input>
      <template #footer>
        <el-button @click="feedbackDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="feedbackSaving" @click="submitFeedbackComment">提交</el-button>
      </template>
    </el-dialog>

    <DelegationInspectDrawer
      v-model="inspectDrawer.visible"
      :mode="inspectDrawer.mode"
      :title="inspectDrawer.title"
      :loading="inspectDrawer.loading"
      :error="inspectDrawer.error"
      :diff="inspectDrawer.diff"
      :repos="inspectDrawer.repos"
      :selected-repo="inspectDrawer.selectedRepo"
      :selected-file="inspectDrawer.selectedFile"
      :artifact="inspectDrawer.artifact"
      :is-mobile="isMobile"
      @select-repo="selectDiffRepo"
      @select-file="selectDiffFile"
    />
  </div>
</template>

<script>
import {
  renderMarkdown,
  imageUrl,
  parseUserMessage,
  parseStreamJson,
  isStreamJson
} from '../lib/formatters.js';
import { copySegment } from '../lib/clipboard.js';
import { shareSession as shareSessionFn } from '../lib/share-session.js';
import { useFeedback } from '../composables/useFeedback.js';
import { useImageUpload } from '../composables/useImageUpload.js';
import { useSlashCommandInteraction } from '../composables/useSlashCommandInteraction.ts';
import { useResumableRun } from '../composables/useResumableRun.js';
import {
  stopRunDelegation,
  integrateRunDelegation,
  cleanupRunDelegationWorktree,
  approveRunOrchestrationPlan,
  rejectRunOrchestrationPlan,
  approveRunPlanStep,
  rejectRunPlanStep,
  getRunDelegationDiff,
  previewRunArtifact,
  retryRunPlanStep,
  resumeRunOrchestrationPlan,
} from '../api/delegation.js';
import {
  mergeDelegationSnapshots,
  applyWorktreeActionResult,
} from '../lib/delegation-state.js';
import {
  createWorkflowPlan,
  listWorkflowPlans,
} from '../api/workflow.js';
import {
  buildCreateRequestFromDraft,
  hasWorkflowDraftBlock,
} from '../lib/workflow-draft-card.js';
import { ref, computed, onMounted, nextTick, watch, provide } from 'vue';
import { ElMessageBox, ElMessage } from 'element-plus';
import ConversationTimeline from './conversation/ConversationTimeline.vue';
import DelegationInspectDrawer from './conversation/DelegationInspectDrawer.vue';
import InputArea from './InputArea.vue';
import CommandPopup from './CommandPopup.vue';
import PendingImageList from './PendingImageList.vue';
import {
  toMessageRole,
  persistedMessageKey,
} from '../lib/conversation-message-view.js';

const ChatPanel = {
    name: 'ChatPanel',
    components: { ConversationTimeline, DelegationInspectDrawer, InputArea, CommandPopup, PendingImageList },
    props: {
      workingDir: { type: String, default: '' },
      agentType: { type: String, default: 'CODEX' },
      environment: { type: String, default: '' },
      runtimeAvailable: { type: Boolean, default: true },
      initialSessionId: { type: String, default: '' },
      initialResumeId: { type: String, default: '' },
      ragEnabled: { type: Boolean, default: true },
      modeId: { type: String, default: '' },
      sessionTitle: { type: String, default: '' },
      agentLabel: { type: String, default: '' },
      currentBranch: { type: String, default: '' },
    },
    emits: ['session-created', 'refresh-history', 'workflow-created'],
    setup(props, { emit }) {
      // ===== 聊天状态(组件自有) =====
      const messages = ref([]);
      const userInput = ref('');
      const subAgentTargets = ref([]);
      const busyDelegationActions = ref({});
      const busyPlanActions = ref({});
      const createdWorkflowsByClientRequestId = ref({});
      const busyWorkflowDraftIds = ref({});
      const workflowDraftErrors = ref({});
      const sending = ref(false);
      const sessionId = ref('');
      const resumeId = ref('');
      const chatContainer = ref(null);
      const isNearBottom = ref(true);
      const ragRecall = ref(localStorage.getItem('ragRecall') !== 'false');

      const workingDirRef = computed(() => props.workingDir);
      const workingDirShort = computed(() => {
        if (!props.workingDir) return '';
        const parts = props.workingDir.split(/[\\/]/).filter(Boolean);
        return parts.slice(-2).join('/') || props.workingDir;
      });

      const isMobile = ref(window.innerWidth <= 768);
      const onResize = () => { isMobile.value = window.innerWidth <= 768; };
      window.addEventListener('resize', onResize);

      // ===== computed =====
      const canShare = computed(() =>
        !!sessionId.value && !sending.value && messages.value.some(m => m.role === 'agent'));
      const canFeedback = computed(() =>
        !!sessionId.value && !sending.value && messages.value.some(m => m.role === 'agent'));
      const showHeaderBar = computed(() =>
        messages.value.length > 0 || !!sessionId.value || sending.value);
      const displaySessionTitle = computed(() => {
        if (props.sessionTitle) return props.sessionTitle;
        const firstUser = messages.value.find(m => m.role === 'user');
        const text = (firstUser && (firstUser.bodyText || firstUser.text) || '').trim();
        if (text) return text.length > 48 ? text.slice(0, 48) + '…' : text;
        return '新对话';
      });
      const showScrollBottomBtn = computed(() =>
        messages.value.length > 0 && !isNearBottom.value);

      const quickPrompts = [
        {
          icon: 'search',
          title: '定位线上异常',
          desc: '根据 traceId、报错栈或日志片段分析根因',
          prompt: '请帮我排查以下问题：\ntraceId / 日志信息：\n现象描述：',
        },
        {
          icon: 'document-checked',
          title: '梳理代码链路',
          desc: '快速理解模块职责、关键调用链与边界约束',
          prompt: '请梳理当前项目中关于 [功能/模块名] 的核心调用链路、分层职责与关键状态流转。',
        },
        {
          icon: 'data-analysis',
          title: '审查改动风险',
          desc: '检查当前分支 diff、潜在回归点与漏测路径',
          prompt: '请审查当前工作区最近的代码改动，重点关注边界条件、并发/幂等与测试覆盖缺口。',
        },
        {
          icon: 'magic-stick',
          title: '设计实现方案',
          desc: '对比可行方案，明确最小改动面与验证清单',
          prompt: '我计划实现 [需求描述]，请结合现有代码结构给出最小改动方案与验证步骤。',
        },
      ];

      const onMessagesScroll = () => {
        const el = chatContainer.value;
        if (!el) return;
        isNearBottom.value = el.scrollHeight - el.scrollTop - el.clientHeight < 100;
      };

      const scrollToBottom = (smooth = true) => {
        const el = chatContainer.value;
        if (!el) return;
        isNearBottom.value = true;
        if (smooth && typeof el.scrollTo === 'function') {
          el.scrollTo({ top: el.scrollHeight, behavior: 'smooth' });
        } else {
          el.scrollTop = el.scrollHeight;
        }
      };

      const applyQuickPrompt = (prompt) => {
        userInput.value = prompt;
        nextTick(() => {
          document.querySelector(
            '.chat-container .conversation-composer textarea',
          )?.focus();
        });
      };

      // ===== 消息渲染辅助 =====
      const addMessage = (role, text) => {
        messages.value.push({ id: null, role, text });
        nextTick(() => scrollToBottom(false));
      };

      const userMessageEntry = (id, content) => {
        const parsed = parseUserMessage(content);
        return { id: id, role: 'user', text: content, bodyText: parsed.text, images: parsed.images };
      };

      // ===== 共享消息视图映射 =====
      const conversationMessages = computed(() => {
        const msgs = messages.value;
        const lastIndex = msgs.length - 1;
        const result = msgs.map((msg, index) => {
          const role = toMessageRole(msg.role);
          const messageKey = msg.id != null ? persistedMessageKey(msg.id) : 'tmp-' + index;
          const isLastAgent = msg.role === 'agent' && index === lastIndex;
          const segments = msg.segments
            ? msg.segments.map(seg => ({
                type: seg.type,
                content: seg.content || '',
                toolName: seg.name,
                commandSummary: seg.commandSummary,
                outputSummary: seg.outputSummary,
                status: seg.status,
                durationMs: seg.durationMs,
                repositoryKey: seg.repositoryKey,
                commandClass: seg.commandClass,
                exitCode: seg.exitCode,
                relativePath: seg.relativePath,
                changeType: seg.changeType,
                suiteName: seg.suiteName,
                summary: seg.summary,
                invocationId: seg.invocationId,
                displayName: seg.displayName,
                mentionName: seg.mentionName,
                revision: seg.revision,
                publicError: seg.publicError,
              }))
            : [];
          return {
            messageKey,
            persistedMessageId: msg.id != null ? msg.id : null,
            role,
            bodyText: msg.bodyText || msg.text || '',
            images: msg.images || [],
            segments,
            createdAt: null,
            recall: msg.recall || null,
            documentReferences: [],
            streaming: isLastAgent && sending.value,
            delegations: msg.delegations || [],
            orchestrationPlan: msg.orchestrationPlan || null,
          };
        });
        // 连接中断提示
        if (sending.value && reconnecting.value && msgs.length > 0) {
          result.push({
            messageKey: 'reconnecting-notice',
            persistedMessageId: null,
            role: 'SYSTEM',
            bodyText: '连接中断，正在恢复...',
            images: [],
            segments: [],
            createdAt: null,
            recall: null,
            documentReferences: [],
            streaming: false,
            delegations: [],
          });
        }
        return result;
      });

      const rewindByMessageId = (msgId) => {
        const index = messages.value.findIndex(m => m.id === msgId);
        if (index >= 0) {
          rewindToMessage(messages.value[index], index);
        }
      };

      // ===== 会话生命周期 =====
      const ensureSession = async () => {
        if (!props.runtimeAvailable) {
          throw new Error('诊断 Agent 当前不可用，无法继续发送');
        }
        if (sessionId.value) return;
        const req = {
          workingDir: props.workingDir,
          agentType: props.agentType,
          env: props.environment || null,
          // 无模式不带 modeId：保持后端"无模式 = 零行为变化"契约
          ...(props.modeId ? { modeId: props.modeId } : {}),
        };
        const res = await fetch('/api/chat/session', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(req),
        });
        if (!res.ok) throw new Error(await res.text());
        const data = await res.json();
        sessionId.value = data.sessionId;
        resumeId.value = '';
        feedback.value = { rating: null, comment: null };
        emit('session-created', {
          sessionId: data.sessionId,
          workingDir: data.workingDir,
          agentType: data.agentType,
          env: data.env || props.environment || '',
        });
      };

      const clearContext = () => {
        resumeId.value = '';
        addMessage('system', '上下文已清除');
        ElMessage.success('上下文已清除');
      };

      async function hydrateSessionDelegations() {
        // Legacy in-chat delegation endpoints have been removed; keep no-op to avoid 404s.
      }

      async function reloadMessages() {
        try {
          const prevRecalls = messages.value
            .filter(function (m) { return m.role === 'agent'; })
            .map(function (m) { return { recall: m.recall || null, recallOpen: !!m.recallOpen }; });
          const data = await fetch('/api/chat/session/' + encodeURIComponent(sessionId.value) + '/messages').then(r => r.json());
          messages.value = [];
          data.forEach(function (msg) {
            if (msg.role === 'user') {
              messages.value.push(userMessageEntry(msg.id, msg.content));
            } else if (msg.role === 'assistant') {
              const segments = isStreamJson(msg.content) ? parseStreamJson(msg.content) : [{ type: 'text', content: msg.content }];
              let recall = null;
              if (msg.recall) { try { recall = JSON.parse(msg.recall); } catch (e) { recall = null; } }
              messages.value.push({ id: msg.id, role: 'agent', segments: segments, recall: recall, recallOpen: false });
            } else if (msg.role === 'system') {
              // 模式切换等系统提示：持久化行，刷新/恢复后仍可见
              messages.value.push({ id: msg.id, role: 'system', text: msg.content });
            }
          });
          let agentIdx = 0;
          messages.value.forEach(function (m) {
            if (m.role === 'agent') {
              const prev = prevRecalls[agentIdx++];
              if (!m.recall && prev && prev.recall) { m.recall = prev.recall; m.recallOpen = prev.recallOpen; }
            }
          });
          await hydrateSessionDelegations(sessionId.value);
          nextTick(() => {
            if (chatContainer.value) chatContainer.value.scrollTop = chatContainer.value.scrollHeight;
          });
        } catch (e) { /* ignore */ }
      }

      // ===== FE-R3.5/R3.6 composable: 分析评价 / 图片附件 / 可恢复 ChatRun / 命令弹窗 =====
      const {
        feedback, feedbackDialogVisible, feedbackCommentDraft, feedbackSaving,
        loadFeedback, persistFeedback, setRating, openFeedbackDialog, submitFeedbackComment
      } = useFeedback({ sessionId });
      const {
        pendingImages, pendingFile, maxImagesPerMessage, maxImageBytes, maxChatFileBytes,
        allowedChatFileExts, readAsDataURL, uploadImageFile, beforeChatImageUpload,
        uploadChatImage, removePendingImage, formatChatFileSize, beforeChatFileUpload,
        uploadChatFile, removePendingFile, handlePaste
      } = useImageUpload({ ensureSession, sessionId, workingDir: workingDirRef });
      const {
        activeRunId, runStatus, lastAppliedEventSeq, reconnecting,
        restoreActiveRun, attachRun, sendMessageStream, resetRunState
      } = useResumableRun({
        messages, userInput, sending, sessionId, resumeId, chatContainer, ragRecall,
        ragEnabled: computed(() => props.ragEnabled),
        pendingImages, pendingFile, workingDir: workingDirRef,
        runtimeAvailable: computed(() => props.runtimeAvailable),
        subAgentTargets,
        shouldAutoScroll: () => isNearBottom.value,
        ensureSession, addMessage, userMessageEntry, reloadMessages, loadFeedback, emit
      });
      const {
        slashCommands, showCommandPopup, selectedCommandIdx, filteredCommands,
        loadSlashCommands, handleArrowUp, handleArrowDown,
        selectCommand, hideCommandPopup
      } = useSlashCommandInteraction({
        userInput,
        loadCommands: async () => {
          if (!workingDirRef.value) return [];
          const response = await fetch(
            '/api/chat/commands?workingDir='
            + encodeURIComponent(workingDirRef.value),
          );
          if (!response.ok) return [];
          const commands = await response.json();
          return Array.isArray(commands) ? commands : [];
        },
        focusTextarea: () => {
          document.querySelector(
            '.chat-container .conversation-composer textarea',
          )?.focus();
        },
      });

      const stopSession = async () => {
        if (!sessionId.value || !sending.value) return;
        if (!activeRunId.value) {
          ElMessage.warning('运行任务标识尚未返回，请稍后重试或刷新页面恢复');
          return;
        }
        try {
          const res = await fetch('/api/chat/runs/' + encodeURIComponent(activeRunId.value) + '/stop', {
            method: 'POST',
          });
          if (!res.ok) throw new Error(await res.text());
          const result = await res.json();
          runStatus.value = result.status || 'CANCEL_REQUESTED';
          addMessage('system', '已请求停止，等待任务退出');
        } catch (e) {
          ElMessage.error('停止失败: ' + (e.message || e));
        }
      };

      const stopSubAgent = async (invocationId) => {
        if (!activeRunId.value || !invocationId) return;
        try {
          const response = await fetch(
            '/api/chat/runs/' + encodeURIComponent(activeRunId.value)
            + '/invocations/' + encodeURIComponent(invocationId) + '/stop',
            { method: 'POST' },
          );
          if (!response.ok) throw new Error('HTTP ' + response.status);
          ElMessage.success('已请求停止该子 agent');
        } catch (error) {
          ElMessage.error('停止子 agent 失败: ' + ((error && error.message) || error));
        }
      };

      const setDelegationBusy = (delegationId, action, busy) => {
        busyDelegationActions.value = {
          ...busyDelegationActions.value,
          [`${delegationId}:${action}`]: busy,
        };
      };

      const updateDelegationCard = (runId, updater) => {
        for (const msg of messages.value) {
          if (msg.role !== 'agent' || !Array.isArray(msg.delegations)) continue;
          if (msg.runId === runId || msg.delegations.some((d) => d.runId === runId)) {
            msg.delegations = updater(msg.delegations);
          }
        }
      };

      const stopDelegation = async ({ runId, delegationId }) => {
        const targetRunId = runId || activeRunId.value;
        if (!targetRunId || !delegationId) return;
        setDelegationBusy(delegationId, 'stop', true);
        try {
          const updated = await stopRunDelegation(targetRunId, delegationId);
          updateDelegationCard(targetRunId, (cards) =>
            mergeDelegationSnapshots(cards, targetRunId, [updated]));
          ElMessage.success('已请求停止该角色任务');
        } catch (error) {
          ElMessage.error('停止角色任务失败: ' + ((error && error.message) || error));
        } finally {
          setDelegationBusy(delegationId, 'stop', false);
        }
      };

      const integrateDelegation = async ({ runId, delegationId }) => {
        const targetRunId = runId || activeRunId.value;
        if (!targetRunId || !delegationId) return;
        setDelegationBusy(delegationId, 'integrate', true);
        try {
          const result = await integrateRunDelegation(targetRunId, delegationId);
          updateDelegationCard(targetRunId, (cards) =>
            applyWorktreeActionResult(cards, result));
          if (result.integrationStatus === 'INTEGRATED') {
            ElMessage.success('已合入当前分支（未自动推送）');
          } else if (result.integrationStatus === 'CONFLICT') {
            ElMessage.warning('存在合并冲突，主工作区保持未修改');
          } else {
            ElMessage.info(result.message || '合入状态已更新');
          }
        } catch (error) {
          ElMessage.error('合入失败: ' + ((error && error.message) || error));
        } finally {
          setDelegationBusy(delegationId, 'integrate', false);
        }
      };

      const cleanupDelegation = async ({ runId, delegationId, discard }) => {
        const targetRunId = runId || activeRunId.value;
        if (!targetRunId || !delegationId) return;
        if (discard) {
          try {
            await ElMessageBox.confirm(
              '丢弃后将清理该角色的隔离 Worktree 目录与未合入私有分支改动，是否继续？',
              '丢弃工作区确认',
              { confirmButtonText: '确认丢弃', cancelButtonText: '取消', type: 'warning' },
            );
          } catch {
            return;
          }
        }
        setDelegationBusy(delegationId, 'cleanup', true);
        try {
          const result = await cleanupRunDelegationWorktree(targetRunId, delegationId);
          updateDelegationCard(targetRunId, (cards) =>
            applyWorktreeActionResult(cards, result));
          ElMessage.success(discard ? '工作区已丢弃并清理' : '工作区已清理');
        } catch (error) {
          ElMessage.error('清理工作区失败: ' + ((error && error.message) || error));
        } finally {
          setDelegationBusy(delegationId, 'cleanup', false);
        }
      };

      const setPlanBusy = (runId, action) => {
        busyPlanActions.value = {
          ...busyPlanActions.value,
          [runId]: action,
        };
      };

      const updateMessagePlan = (runId, plan) => {
        for (const msg of messages.value) {
          if (msg.role === 'agent' && (msg.runId === runId || msg.orchestrationPlan?.parentRunId === runId)) {
            msg.orchestrationPlan = plan;
          }
        }
      };

      const approvePlan = async ({ runId, comment }) => {
        const targetRunId = runId || activeRunId.value;
        if (!targetRunId) return;
        setPlanBusy(targetRunId, 'approve');
        try {
          const updated = await approveRunOrchestrationPlan(targetRunId, comment);
          updateMessagePlan(targetRunId, updated);
          ElMessage.success('已确认执行计划');
        } catch (error) {
          ElMessage.error('确认计划失败: ' + ((error && error.message) || error));
        } finally {
          setPlanBusy(targetRunId, '');
        }
      };

      const rejectPlan = async ({ runId, comment }) => {
        const targetRunId = runId || activeRunId.value;
        if (!targetRunId) return;
        setPlanBusy(targetRunId, 'reject');
        try {
          const updated = await rejectRunOrchestrationPlan(targetRunId, comment);
          updateMessagePlan(targetRunId, updated);
          ElMessage.info('已驳回计划，等待主 Agent 调整');
        } catch (error) {
          ElMessage.error('驳回计划失败: ' + ((error && error.message) || error));
        } finally {
          setPlanBusy(targetRunId, '');
        }
      };

      const busyPlanStepKey = ref('');

      const approvePlanStep = async ({ runId, stepId, comment }) => {
        const targetRunId = runId || activeRunId.value;
        if (!targetRunId || !stepId) return;
        busyPlanStepKey.value = `${targetRunId}:${stepId}:approve`;
        try {
          const updated = await approveRunPlanStep(targetRunId, stepId, comment);
          updateMessagePlan(targetRunId, updated);
          ElMessage.success('已放行下一阶段');
        } catch (error) {
          ElMessage.error('放行门禁失败: ' + ((error && error.message) || error));
        } finally {
          busyPlanStepKey.value = '';
        }
      };

      const rejectPlanStep = async ({ runId, stepId, comment }) => {
        const targetRunId = runId || activeRunId.value;
        if (!targetRunId || !stepId) return;
        busyPlanStepKey.value = `${targetRunId}:${stepId}:reject`;
        try {
          const updated = await rejectRunPlanStep(targetRunId, stepId, comment);
          updateMessagePlan(targetRunId, updated);
          ElMessage.info('已驳回该阶段门禁');
        } catch (error) {
          ElMessage.error('驳回门禁失败: ' + ((error && error.message) || error));
        } finally {
          busyPlanStepKey.value = '';
        }
      };

      const inspectDrawer = ref({
        visible: false,
        mode: 'diff',
        title: '',
        loading: false,
        error: '',
        runId: '',
        delegationId: '',
        repos: [],
        selectedRepo: '',
        selectedFile: '',
        diff: null,
        artifact: null,
      });

      const findDelegationCard = (runId, delegationId) => {
        for (const msg of messages.value) {
          if (!Array.isArray(msg.delegations)) continue;
          const hit = msg.delegations.find((d) =>
            d.delegationId === delegationId && (!runId || d.runId === runId));
          if (hit) return hit;
        }
        return null;
      };

      const loadDelegationDiff = async (repoRelPath, filePath) => {
        const state = inspectDrawer.value;
        state.loading = true;
        state.error = '';
        try {
          const result = await getRunDelegationDiff(state.runId, state.delegationId, {
            repoRelPath: repoRelPath || undefined,
            filePath: filePath || undefined,
          });
          state.diff = result;
          state.selectedRepo = repoRelPath || result?.repoRelPath || '';
          state.selectedFile = filePath || '';
        } catch (error) {
          state.error = '读取 Diff 失败: ' + ((error && error.message) || error);
        } finally {
          state.loading = false;
        }
      };

      const openDelegationDiff = async ({ runId, delegationId }) => {
        const targetRunId = runId || activeRunId.value;
        if (!targetRunId || !delegationId) return;
        const card = findDelegationCard(targetRunId, delegationId);
        const repos = (card?.worktree?.repos || []).map((r) => r.repoRelPath || '.');
        inspectDrawer.value = {
          visible: true,
          mode: 'diff',
          title: card ? `Diff 检视 · ${card.displayName} #${card.sequenceNo}` : 'Diff 检视',
          loading: true,
          error: '',
          runId: targetRunId,
          delegationId,
          repos,
          selectedRepo: repos[0] || '',
          selectedFile: '',
          diff: null,
          artifact: null,
        };
        await loadDelegationDiff(repos[0] || '', '');
      };

      const selectDiffRepo = (repoRelPath) => {
        void loadDelegationDiff(repoRelPath, '');
      };

      const selectDiffFile = (filePath) => {
        void loadDelegationDiff(inspectDrawer.value.selectedRepo, filePath);
      };

      const openArtifactPreview = async ({ runId, path, delegationId }) => {
        const targetRunId = runId || activeRunId.value;
        if (!targetRunId || !path) return;
        inspectDrawer.value = {
          visible: true,
          mode: 'artifact',
          title: `产物预览 · ${path}`,
          loading: true,
          error: '',
          runId: targetRunId,
          delegationId: delegationId || '',
          repos: [],
          selectedRepo: '',
          selectedFile: '',
          diff: null,
          artifact: null,
        };
        try {
          inspectDrawer.value.artifact = await previewRunArtifact(targetRunId, path, delegationId);
        } catch (error) {
          inspectDrawer.value.error = '读取产物失败: ' + ((error && error.message) || error);
        } finally {
          inspectDrawer.value.loading = false;
        }
      };

      const retryPlanStep = async ({ runId, stepId }) => {
        const targetRunId = runId || activeRunId.value;
        if (!targetRunId || !stepId) return;
        busyPlanStepKey.value = `${targetRunId}:${stepId}:retry`;
        try {
          await retryRunPlanStep(targetRunId, stepId);
          ElMessage.success(`已重新派发步骤 ${stepId}`);
        } catch (error) {
          ElMessage.error('重试步骤失败: ' + ((error && error.message) || error));
        } finally {
          busyPlanStepKey.value = '';
        }
      };

      const resumePlan = async ({ runId }) => {
        if (!runId || sending.value) return;
        setPlanBusy(runId, 'resume');
        try {
          const result = await resumeRunOrchestrationPlan(runId);
          ElMessage.success(
            `已发起续跑（跳过 ${result.completedStepCount} 个已完成步骤，待执行 ${result.remainingStepCount} 步）`,
          );
          await attachRun(result.resumedRunId, result.status);
        } catch (error) {
          ElMessage.error('续跑计划失败: ' + ((error && error.message) || error));
        } finally {
          setPlanBusy(runId, '');
        }
      };

      const clearConversation = () => {
        resetRunState();
        sending.value = false;
        sessionId.value = '';
        resumeId.value = '';
        messages.value = [];
        busyWorkflowDraftIds.value = {};
        workflowDraftErrors.value = {};
        feedback.value = { rating: null, comment: null };
        pendingImages.value = [];
        pendingFile.value = null;
        subAgentTargets.value = [];
        busyDelegationActions.value = {};
        busyPlanActions.value = {};
        busyPlanStepKey.value = '';
        inspectDrawer.value = { ...inspectDrawer.value, visible: false, diff: null, artifact: null, error: '' };
      };

      const shareSession = () => shareSessionFn(sessionId.value);

      // ===== 对话回退 =====
      const rewindToMessage = async (msg, index) => {
        if (sending.value) { ElMessage.warning('请先停止当前对话再回退'); return; }
        if (msg.id == null) { ElMessage.warning('该消息尚未持久化, 请稍候再试'); return; }
        const toDelete = messages.value.slice(index).filter(m => m.role === 'user' || m.role === 'agent').length;
        try {
          await ElMessageBox.confirm(
            '将删除此条消息及其之后的 ' + toDelete + ' 条对话, 并清空当前会话的 resumeId. 是否继续?',
            '从这里重开',
            { confirmButtonText: '确认回退', cancelButtonText: '取消', type: 'warning' });
        } catch (e) { return; }
        try {
          const url = '/api/chat/session/' + encodeURIComponent(sessionId.value) + '/messages?fromId=' + encodeURIComponent(msg.id);
          const res = await fetch(url, { method: 'DELETE' });
          if (!res.ok) throw new Error('HTTP ' + res.status);
          const result = await res.json();
          messages.value = messages.value.slice(0, index);
          resumeId.value = '';
          if (result.prefillContent) { userInput.value = result.prefillContent; }
          ElMessage.success('已回退, 删除 ' + result.deletedCount + ' 条消息');
          emit('refresh-history');
          nextTick(() => {
            const ta = document.querySelector('.chat-input-area textarea');
            if (ta) ta.focus();
          });
        } catch (e) {
          ElMessage.error('回退失败: ' + (e.message || e));
        }
      };

      // ===== 恢复历史会话(宿主通过 initialSessionId 触发) =====
      const applyResume = async (sid, rid) => {
        if (!sid) return;
        try {
          const data = await fetch('/api/chat/session/' + encodeURIComponent(sid) + '/messages').then(r => r.json());
          sessionId.value = sid;
          resumeId.value = rid || '';
          messages.value = [];
          data.forEach(function (msg) {
            if (msg.role === 'user') {
              messages.value.push(userMessageEntry(msg.id, msg.content));
            } else if (msg.role === 'assistant') {
              const segments = isStreamJson(msg.content) ? parseStreamJson(msg.content) : [{ type: 'text', content: msg.content }];
              let recall = null;
              if (msg.recall) { try { recall = JSON.parse(msg.recall); } catch (e) { recall = null; } }
              messages.value.push({ id: msg.id, role: 'agent', segments: segments, recall: recall, recallOpen: false });
            } else if (msg.role === 'system') {
              // 模式切换等系统提示：持久化行，刷新/恢复后仍可见
              messages.value.push({ id: msg.id, role: 'system', text: msg.content });
            }
          });
          loadFeedback(sid);
          await hydrateSessionDelegations(sid);
          await syncCreatedWorkflowDrafts();
          addMessage('system', '已恢复历史会话');
          ElMessage.success('已恢复历史会话');
          await restoreActiveRun(sid);
        } catch (e) {
          ElMessage.error('恢复会话失败');
        }
      };

      const hasAnyWorkflowDraftInMessages = () => messages.value.some((msg) => {
        if (msg.role !== 'agent' || !Array.isArray(msg.segments)) return false;
        return msg.segments.some((seg) => seg.type === 'text' && hasWorkflowDraftBlock(seg.content));
      });

      const syncCreatedWorkflowDrafts = async () => {
        if (!hasAnyWorkflowDraftInMessages()) return;
        try {
          const res = await listWorkflowPlans({ bucket: 'ALL', limit: 200 });
          const next = { ...createdWorkflowsByClientRequestId.value };
          for (const item of res?.items || []) {
            if (item?.clientRequestId) {
              next[item.clientRequestId] = {
                id: item.id,
                workflowState: item.workflowState,
              };
            }
          }
          createdWorkflowsByClientRequestId.value = next;
        } catch {
          // 特性未启用或网络异常时保持静默降级
        }
      };

      const confirmWorkflowDraft = async (draft) => {
        const key = draft?.clientRequestId;
        if (!key || busyWorkflowDraftIds.value[key]) return;
        busyWorkflowDraftIds.value = { ...busyWorkflowDraftIds.value, [key]: true };
        const nextErrors = { ...workflowDraftErrors.value };
        delete nextErrors[key];
        workflowDraftErrors.value = nextErrors;
        try {
          const payload = buildCreateRequestFromDraft(draft, props.workingDir, sessionId.value);
          const created = await createWorkflowPlan(payload);
          createdWorkflowsByClientRequestId.value = {
            ...createdWorkflowsByClientRequestId.value,
            [key]: {
              id: created.id,
              workflowState: created.workflowState,
            },
          };
          ElMessage.success(`已创建并启动并行任务：${created.title || created.id}`);
          emit('workflow-created', created);
        } catch (err) {
          const msg = err instanceof Error && err.message ? err.message : '创建并行任务失败';
          workflowDraftErrors.value = { ...workflowDraftErrors.value, [key]: msg };
          ElMessage.error(msg);
        } finally {
          const nextBusy = { ...busyWorkflowDraftIds.value };
          delete nextBusy[key];
          busyWorkflowDraftIds.value = nextBusy;
        }
      };

      // ===== watch / 生命周期 =====
      watch(ragRecall, (v) => { localStorage.setItem('ragRecall', v ? 'true' : 'false'); });

      watch(userInput, (val) => {
        if (val && val.startsWith('/') && val.indexOf(' ') < 0 && slashCommands.value.length > 0) {
          showCommandPopup.value = true;
          selectedCommandIdx.value = 0;
        } else {
          showCommandPopup.value = false;
        }
      });

      watch(() => props.workingDir, () => {
        clearConversation();
        loadSlashCommands();
        restoreActiveRun('');
      });

      watch(() => props.initialSessionId, (newVal) => {
        if (newVal && newVal !== sessionId.value) {
          applyResume(newVal, props.initialResumeId);
        } else if (!newVal) {
          clearConversation();
        }
      });

      onMounted(() => {
        loadSlashCommands();
        if (props.initialSessionId) {
          applyResume(props.initialSessionId, props.initialResumeId);
        }
        if (!props.initialSessionId) restoreActiveRun('');
      });

      // provide 输入区所需的状态和方法,避免 prop drilling
      provide('inputAreaState', {
        userInput, sending, sessionId, ragRecall,
        workingDir: computed(() => props.workingDir),
        runtimeAvailable: computed(() => props.runtimeAvailable),
        ragEnabled: computed(() => props.ragEnabled),
        pendingImages, pendingFile, maxImagesPerMessage,
        showCommandPopup, filteredCommands, selectedCommandIdx, subAgentTargets,
      });
      provide('inputAreaActions', {
        handleArrowUp, handleArrowDown, selectCommand, hideCommandPopup,
        handlePaste, clearContext, stopSession, sendMessageStream,
        uploadChatImage, beforeChatImageUpload, removePendingImage,
        uploadChatFile, beforeChatFileUpload, removePendingFile, formatChatFileSize,
        updateSubAgentTargets: (targets) => { subAgentTargets.value = targets; },
      });

      return {
        // state
        messages, conversationMessages, userInput, sending, sessionId, activeRunId, runStatus, reconnecting, chatContainer,
        busyDelegationActions, busyPlanActions, busyPlanStepKey, inspectDrawer,
        createdWorkflowsByClientRequestId, busyWorkflowDraftIds, workflowDraftErrors,
        feedback, feedbackDialogVisible, feedbackCommentDraft, feedbackSaving,
        showCommandPopup, selectedCommandIdx, filteredCommands,
        pendingImages, maxImagesPerMessage, pendingFile,
        ragRecall, isMobile, isNearBottom, quickPrompts,
        // computed
        canShare, canFeedback, showHeaderBar, displaySessionTitle, showScrollBottomBtn, workingDirShort,
        // shared formatters
        renderMarkdown, imageUrl,
        // methods
        onMessagesScroll, scrollToBottom, applyQuickPrompt,
        setRating, openFeedbackDialog, submitFeedbackComment, shareSession,
        rewindToMessage, rewindByMessageId, copySegment,
        handleArrowUp, handleArrowDown, selectCommand, hideCommandPopup, handlePaste,
        clearContext, stopSession, stopSubAgent, stopDelegation, integrateDelegation, cleanupDelegation, approvePlan, rejectPlan, approvePlanStep, rejectPlanStep, retryPlanStep, resumePlan, openDelegationDiff, selectDiffRepo, selectDiffFile, openArtifactPreview, confirmWorkflowDraft, sendMessageStream,
        uploadChatImage, beforeChatImageUpload, removePendingImage,
        uploadChatFile, beforeChatFileUpload, removePendingFile, formatChatFileSize,
      };
    },
  };

export default ChatPanel;
</script>
