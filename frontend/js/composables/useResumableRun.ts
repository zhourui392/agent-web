/**
 * useResumableRun composable: ChatPanel 可恢复 ChatRun 编排切片(FE-R3.6)。
 *
 * 从 chat-panel.js setup 抽出: run 状态(activeRunId/runStatus/lastAppliedEventSeq/
 * reconnecting + 闭包变量 currentES/restoringActiveRun/runStore) + SSE 订阅/事件处理/
 * run 提交/恢复/停止/重置。
 *
 * 这是 ChatPanel 最复杂的切片,与组件状态紧密耦合:messages/userInput/sending/
 * sessionId/resumeId/chatContainer/ragRecall/pendingImages/pendingFile/workingDir +
 * ensureSession/addMessage/userMessageEntry/reloadMessages/loadFeedback/emit 全部
 * 以参数注入。行为照搬 chat-panel.js 原内联实现,零逻辑变更。
 *
 * 依赖 lib/chat-run-state(createStore/selectActiveRun) + lib/resumable-sse-client(open) +
 * lib/formatters(parseStreamJson/isStreamJson) + ElMessage/nextTick。
 */
import { ref, nextTick, type Ref } from 'vue';
import { ElMessage } from 'element-plus';
import { createStore, selectActiveRun } from '../lib/chat-run-state.js';
import { resolveRecallFlag } from '../lib/recall-submit.js';
import type { SubAgentTarget } from '../lib/sub-agent-mention.js';
import { getRunOrchestrationPlan, listRunDelegations } from '../api/delegation.js';
import {
  applyDelegationEvent,
  mergeDelegationSnapshots,
  type DelegationCardState,
  type DelegationSseEventType,
  type DelegationView,
} from '../lib/delegation-state.js';
import {
  parseOrchestrationPlanEvent,
  type OrchestrationPlanView,
} from '../lib/orchestration-plan-state.js';
import { open as openResumableSse } from '../lib/resumable-sse-client.js';
import {
  parseStreamJson,
  isStreamJson,
  agentChunkToStreamJson,
  runtimeToolStartedToStreamJson,
  runtimeToolFinishedToStreamJson,
} from '../lib/formatters.js';

// 消息结构宽松 typing:chat-panel.js 的 messages 是 ref([]),元素含 role/id/segments 等
interface ChatMessage {
  id: number | null;
  role: string;
  text?: string;
  bodyText?: string;
  images?: string[];
  segments?: { type: string; content: string }[];
  recall?: unknown;
  recallOpen?: boolean;
  runId?: string;
  delegations?: DelegationCardState[];
  orchestrationPlan?: OrchestrationPlanView | null;
  [key: string]: unknown;
}

interface PendingImage { path: string; previewUrl: string; name: string }
interface PendingFile { path: string; name: string; size: number }

interface ResumableRunParams {
  messages: Ref<ChatMessage[]>;
  userInput: Ref<string>;
  sending: Ref<boolean>;
  sessionId: Ref<string>;
  resumeId: Ref<string>;
  chatContainer: Ref<HTMLElement | null>;
  ragRecall: Ref<boolean>;
  ragEnabled: Ref<boolean>;
  pendingImages: Ref<PendingImage[]>;
  pendingFile: Ref<PendingFile | null>;
  workingDir: Ref<string>;
  runtimeAvailable: Ref<boolean>;
  subAgentTargets: Ref<SubAgentTarget[]>;
  shouldAutoScroll?: () => boolean;
  ensureSession: () => Promise<void>;
  addMessage: (role: string, text: string) => void;
  userMessageEntry: (id: number | null, content: string) => ChatMessage;
  reloadMessages: () => Promise<void>;
  loadFeedback: (sid: string) => Promise<void>;
  emit: (event: string, ...args: unknown[]) => void;
}

export function useResumableRun(p: ResumableRunParams): {
  activeRunId: Ref<string>;
  runStatus: Ref<string>;
  lastAppliedEventSeq: Ref<number>;
  reconnecting: Ref<boolean>;
  restoreActiveRun: (preferredSessionId: string) => Promise<void>;
  attachRun: (runId: string, status?: string) => Promise<void>;
  sendMessageStream: () => void;
  resetRunState: () => void;
} {
  const activeRunId = ref('');
  const runStatus = ref('');
  const lastAppliedEventSeq = ref(0);
  const reconnecting = ref(false);

  // 闭包变量(非 ref,同原 chat-panel.js 实现):每实例独立
  let currentES: ReturnType<typeof openResumableSse> | null = null;
  let restoringActiveRun = false;
  let runStore: ReturnType<typeof createStore> | null = null;

  async function ensureRunStore() {
    if (runStore) return runStore;
    let userKey = 'anonymous';
    try {
      const status = await fetch('/api/auth/status').then((r) => r.json());
      userKey = status.userId || status.username || userKey;
    } catch (e) { /* 使用 anonymous 隔离桶 */ }
    runStore = createStore(localStorage, userKey);
    return runStore;
  }

  async function queryActiveRuns() {
    const response = await fetch('/api/chat/runs/active');
    if (!response.ok) throw new Error('HTTP ' + response.status);
    const runs = await response.json();
    return Array.isArray(runs) ? runs : [];
  }

  async function saveRunMarker(extra?: Record<string, unknown>) {
    if (!activeRunId.value) return;
    const store = await ensureRunStore();
    store.put(Object.assign({
      runId: activeRunId.value,
      sessionId: p.sessionId.value,
      workingDir: p.workingDir.value,
      lastAppliedEventSeq: lastAppliedEventSeq.value,
      startedAt: Date.now(),
    }, extra || {}));
  }

  async function removeRunMarker(runId: string) {
    const store = await ensureRunStore();
    store.remove(runId);
  }

  function createResumableRenderer(msgIndex: number, runId: string) {
    const chunks: string[] = [];
    const subAgentSegments = new Map<string, {
      type: 'sub_agent';
      invocationId: string;
      displayName: string;
      mentionName: string;
      revision: number;
      status: string;
      content: string;
      publicError: string | null;
    }>();
    let delegations: DelegationCardState[] = [];
    let orchestrationPlan: OrchestrationPlanView | null = null;
    let flushTimer: ReturnType<typeof setTimeout> | null = null;
    function flush() {
      if (flushTimer) { clearTimeout(flushTimer); flushTimer = null; }
      const target = p.messages.value[msgIndex];
      if (!target || target.role !== 'agent') return;
      const output = chunks.join('\n');
      const baseSegments = output
        ? (isStreamJson(output) ? parseStreamJson(output) : [{ type: 'text', content: output }])
        : [];
      target.segments = [...baseSegments, ...subAgentSegments.values()];
      if (delegations.length > 0 || (target.delegations && target.delegations.length > 0)) {
        target.delegations = delegations;
      }
      if (orchestrationPlan) {
        target.orchestrationPlan = orchestrationPlan;
      }
      nextTick(() => {
        if (!p.chatContainer.value) return;
        const autoScroll = p.shouldAutoScroll ? p.shouldAutoScroll() : true;
        if (autoScroll) {
          p.chatContainer.value.scrollTop = p.chatContainer.value.scrollHeight;
        }
      });
    }
    return {
      recall: function (data: string) {
        const target = p.messages.value[msgIndex];
        if (!target || target.role !== 'agent') return;
        try { target.recall = JSON.parse(data); target.recallOpen = false; } catch (e) { /* ignore */ }
      },
      chunk: function (data: string) {
        chunks.push(data);
        if (!flushTimer) flushTimer = setTimeout(flush, 100);
      },
      agentChunk: function (data: string) {
        const streamJson = agentChunkToStreamJson(data);
        if (!streamJson) return;
        chunks.push(streamJson);
        if (!flushTimer) flushTimer = setTimeout(flush, 100);
      },
      toolStarted: function (data: string) {
        const streamJson = runtimeToolStartedToStreamJson(data);
        if (!streamJson) return;
        chunks.push(streamJson);
        if (!flushTimer) flushTimer = setTimeout(flush, 100);
      },
      toolFinished: function (data: string) {
        const streamJson = runtimeToolFinishedToStreamJson(data);
        if (!streamJson) return;
        chunks.push(streamJson);
        if (!flushTimer) flushTimer = setTimeout(flush, 100);
      },
      subAgent: function (eventType: 'sub_agent_status' | 'sub_agent_delta' | 'sub_agent_result', data: string) {
        let payload: Record<string, unknown>;
        try {
          const parsed = JSON.parse(data || '{}');
          if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return;
          payload = parsed as Record<string, unknown>;
        } catch {
          return;
        }
        const invocationId = typeof payload.invocationId === 'string' ? payload.invocationId : '';
        if (!invocationId) return;
        const previous = subAgentSegments.get(invocationId);
        const status = typeof payload.status === 'string'
          ? payload.status : previous?.status || 'RUNNING';
        let content = previous?.content || '';
        if (eventType === 'sub_agent_delta' && typeof payload.text === 'string') {
          content += payload.text;
        } else if (eventType === 'sub_agent_result' && typeof payload.output === 'string') {
          content = payload.output;
        }
        const revision = typeof payload.revision === 'number'
          ? payload.revision : previous?.revision || 1;
        const publicError = typeof payload.publicError === 'string'
          ? payload.publicError
          : previous?.publicError || null;
        subAgentSegments.set(invocationId, {
          type: 'sub_agent',
          invocationId,
          displayName: typeof payload.displayName === 'string'
            ? payload.displayName : previous?.displayName || invocationId.slice(0, 8),
          mentionName: typeof payload.mentionName === 'string'
            ? payload.mentionName : previous?.mentionName || invocationId.slice(0, 8),
          revision,
          status,
          content,
          publicError,
        });
        flush();
      },
      delegation: function (eventType: DelegationSseEventType, data: string) {
        delegations = applyDelegationEvent(delegations, runId, eventType, data);
        flush();
      },
      mergeDelegations: function (views: ReadonlyArray<DelegationView>) {
        if (!Array.isArray(views) || views.length === 0) return;
        delegations = mergeDelegationSnapshots(delegations, runId, views);
        flush();
      },
      planUpdated: function (data: string) {
        const parsed = parseOrchestrationPlanEvent(data);
        if (!parsed) return;
        orchestrationPlan = parsed;
        flush();
      },
      setPlan: function (plan: OrchestrationPlanView | null) {
        if (!plan) return;
        orchestrationPlan = plan;
        flush();
      },
      flush: flush,
    };
  }

  function rememberEventCursor(event: { lastEventId?: string | number }) {
    const sequence = Number(event.lastEventId || 0);
    if (sequence > lastAppliedEventSeq.value) {
      lastAppliedEventSeq.value = sequence;
      saveRunMarker();
    }
  }

  async function finishResumableRun(runId: string, terminalData: string, renderer: ReturnType<typeof createResumableRenderer>) {
    renderer.flush();
    let terminal: { status?: string; errorMessage?: string } = {};
    try { terminal = JSON.parse(terminalData || '{}'); } catch (e) { terminal = {}; }
    runStatus.value = terminal.status || 'FAILED';
    p.sending.value = false;
    reconnecting.value = false;
    if (currentES) { currentES.close(); currentES = null; }
    await removeRunMarker(runId);
    activeRunId.value = '';
    lastAppliedEventSeq.value = 0;
    await p.reloadMessages();
    if (runStatus.value === 'SUCCEEDED') p.addMessage('system', '任务已完成');
    else if (runStatus.value === 'CANCELLED') p.addMessage('system', '任务已取消');
    else p.addMessage('error', terminal.errorMessage || '任务执行失败');
    p.emit('refresh-history');
  }

  async function handleExpiredCursor(runId: string, data: string) {
    let expired: { lastEventSeq?: number } = {};
    try { expired = JSON.parse(data || '{}'); } catch (e) { expired = {}; }
    await p.reloadMessages();
    p.addMessage('system', '早期流式片段已过期，已重新加载持久化消息');
    try {
      const statusResponse = await fetch('/api/chat/runs/' + encodeURIComponent(runId));
      if (!statusResponse.ok) throw new Error('HTTP ' + statusResponse.status);
      const status: { status?: string; lastEventSeq?: number } = await statusResponse.json();
      runStatus.value = status.status || '';
      if (['PENDING', 'RUNNING', 'CANCEL_REQUESTED'].indexOf(runStatus.value) >= 0) {
        const msgIndex = p.messages.value.length;
        p.messages.value.push({ id: null, role: 'agent', runId, segments: [], recall: null, recallOpen: false });
        p.sending.value = true;
        subscribeResumableRun(runId, Number(expired.lastEventSeq || status.lastEventSeq || 0), msgIndex, true);
        return;
      }
    } catch (e) { /* 终态或已不可见，按快照收口 */ }
    p.sending.value = false;
    await removeRunMarker(runId);
    activeRunId.value = '';
  }

  function redirectToLogin() {
    fetch('/api/auth/status').then((r) => r.json()).then((status: { authenticated?: boolean; loginUrl?: string }) => {
      if (!status.authenticated && status.loginUrl) window.location.href = status.loginUrl;
    }).catch(() => {});
  }

  function subscribeResumableRun(runId: string, cursor: number, msgIndex: number, hydrateDelegations = false) {
    const renderer = createResumableRenderer(msgIndex, runId);
    const targetMessage = p.messages.value[msgIndex];
    if (targetMessage && targetMessage.role === 'agent') {
      targetMessage.runId = runId;
    }
    if (hydrateDelegations) {
      listRunDelegations(runId)
        .then((views) => renderer.mergeDelegations(views))
        .catch(() => { /* 无委派或接口不可用时静默忽略 */ });
      getRunOrchestrationPlan(runId)
        .then((plan) => renderer.setPlan(plan))
        .catch(() => { /* 无计划或接口不可用时静默忽略 */ });
    }
    const url = '/api/chat/runs/' + encodeURIComponent(runId) + '/events';
    const client = openResumableSse(url, { after: Math.max(0, Number(cursor) || 0) });
    currentES = client;
    client.addEventListener('run_status', (event: { lastEventId?: string | number; data: string }) => {
      rememberEventCursor(event);
      reconnecting.value = false;
      try { runStatus.value = JSON.parse(event.data).status || runStatus.value; } catch (e) { /* ignore */ }
    });
    client.addEventListener('recall', (event: { lastEventId?: string | number; data: string }) => {
      rememberEventCursor(event);
      reconnecting.value = false;
      renderer.recall(event.data);
    });
    client.addEventListener('chunk', (event: { lastEventId?: string | number; data: string }) => {
      rememberEventCursor(event);
      reconnecting.value = false;
      renderer.chunk(event.data);
    });
    client.addEventListener('agent_chunk', (event: { lastEventId?: string | number; data: string }) => {
      rememberEventCursor(event);
      reconnecting.value = false;
      renderer.agentChunk(event.data);
    });
    client.addEventListener('tool_started', (event: { lastEventId?: string | number; data: string }) => {
      rememberEventCursor(event);
      reconnecting.value = false;
      renderer.toolStarted(event.data);
    });
    client.addEventListener('tool_finished', (event: { lastEventId?: string | number; data: string }) => {
      rememberEventCursor(event);
      reconnecting.value = false;
      renderer.toolFinished(event.data);
    });
    client.addEventListener('sub_agent_status', (event: { lastEventId?: string | number; data: string }) => {
      rememberEventCursor(event);
      reconnecting.value = false;
      renderer.subAgent('sub_agent_status', event.data);
    });
    client.addEventListener('sub_agent_delta', (event: { lastEventId?: string | number; data: string }) => {
      rememberEventCursor(event);
      reconnecting.value = false;
      renderer.subAgent('sub_agent_delta', event.data);
    });
    client.addEventListener('sub_agent_result', (event: { lastEventId?: string | number; data: string }) => {
      rememberEventCursor(event);
      reconnecting.value = false;
      renderer.subAgent('sub_agent_result', event.data);
    });
    const delegationEvents: DelegationSseEventType[] = [
      'delegation_created',
      'delegation_status',
      'delegation_delta',
      'delegation_result',
      'delegation_integrated',
    ];
    for (const eventType of delegationEvents) {
      client.addEventListener(eventType, (event: { lastEventId?: string | number; data: string }) => {
        rememberEventCursor(event);
        reconnecting.value = false;
        renderer.delegation(eventType, event.data);
      });
    }
    client.addEventListener('orchestration_plan_updated', (event: { lastEventId?: string | number; data: string }) => {
      rememberEventCursor(event);
      reconnecting.value = false;
      renderer.planUpdated(event.data);
    });
    client.addEventListener('ping', () => { reconnecting.value = false; });
    client.addEventListener('reconnecting', () => { reconnecting.value = true; });
    client.addEventListener('terminal', (event: { lastEventId?: string | number; data: string }) => {
      rememberEventCursor(event);
      finishResumableRun(runId, event.data, renderer);
    });
    client.addEventListener('cursor_expired', (event: { data: string }) => {
      currentES = null;
      handleExpiredCursor(runId, event.data);
    });
    client.addEventListener('unauthorized', redirectToLogin);
    client.addEventListener('fatal', (event: { data: string }) => {
      renderer.flush();
      p.sending.value = false;
      reconnecting.value = false;
      currentES = null;
      p.addMessage('error', event.data || 'SSE 连接错误');
      if (event.data === 'HTTP 404') {
        removeRunMarker(runId);
        activeRunId.value = '';
      }
    });
  }

  async function restoreActiveRun(preferredSessionId: string) {
    if (restoringActiveRun || p.sending.value || !p.workingDir.value) return;
    restoringActiveRun = true;
    try {
      const activeRuns = await queryActiveRuns();
      const store = await ensureRunStore();
      const localRuns = store.list();
      const activeIds: Record<string, boolean> = {};
      activeRuns.forEach((run: { runId: string }) => { activeIds[run.runId] = true; });
      Object.keys(localRuns).forEach((runId) => {
        if (!activeIds[runId]) store.remove(runId);
      });
      let selected = preferredSessionId
        ? activeRuns.find((run: { sessionId: string }) => run.sessionId === preferredSessionId)
        : null;
      if (!selected) {
        selected = selectActiveRun(activeRuns, localRuns, p.workingDir.value);
      }
      if (!selected) return;

      p.sessionId.value = selected.sessionId;
      p.resumeId.value = '';
      activeRunId.value = selected.runId;
      runStatus.value = selected.status;
      lastAppliedEventSeq.value = 0;
      p.sending.value = true;
      reconnecting.value = false;
      await p.reloadMessages();
      p.addMessage('system', '正在恢复运行中的任务');
      const msgIndex = p.messages.value.length;
      p.messages.value.push({ id: null, role: 'agent', runId: selected.runId, segments: [], recall: null, recallOpen: false });
      await saveRunMarker({
        workingDir: selected.workingDir,
        startedAt: selected.startedAt || selected.createdAt || Date.now(),
      });
      p.emit('session-created', {
        sessionId: selected.sessionId,
        workingDir: selected.workingDir,
        agentType: selected.agentType,
      });
      // 新页面没有旧的局部渲染状态，必须从 0 回放完整保留窗口；同页断线由客户端按 cursor 续传。
      subscribeResumableRun(selected.runId, 0, msgIndex, true);
    } catch (e) {
      ElMessage.warning('恢复运行中任务失败: ' + ((e as Error).message || String(e)));
    } finally {
      restoringActiveRun = false;
    }
  }

  function newIdempotencyKey() {
    if (window.crypto && typeof window.crypto.randomUUID === 'function') {
      return window.crypto.randomUUID();
    }
    return Date.now().toString(36) + '-' + Math.random().toString(36).substring(2);
  }

  async function submitResumableRun(idempotencyKey: string, payload: Record<string, unknown>) {
    let lastError: Error | null = null;
    for (let attempt = 0; attempt < 2; attempt++) {
      try {
        return await fetch('/api/chat/session/' + encodeURIComponent(p.sessionId.value) + '/runs', {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            'Idempotency-Key': idempotencyKey,
          },
          body: JSON.stringify(payload),
        });
      } catch (e) {
        lastError = e as Error;
        if (attempt === 0) await new Promise((resolve) => setTimeout(resolve, 1000));
      }
    }
    throw lastError || new Error('提交任务失败');
  }

  async function sendMessageResumable() {
    if (!p.runtimeAvailable.value || !p.workingDir.value
      || !p.userInput.value.trim() || p.sending.value) return;
    try {
      await p.ensureSession();
    } catch (error) {
      ElMessage.error('创建会话失败: ' + (error as Error).message);
      return;
    }

    const baseText = p.userInput.value.trim();
    const imagePaths = p.pendingImages.value.map((img) => img.path);
    const filePath = p.pendingFile.value ? p.pendingFile.value.path : null;
    let message = baseText;
    if (imagePaths.length) message += '\n' + imagePaths.join('\n');
    if (filePath) message += '\n\n[附件清单]\n- ' + filePath;
    p.messages.value.push(p.userMessageEntry(null, message));
    p.userInput.value = '';
    p.pendingImages.value = [];
    p.pendingFile.value = null;
    p.sending.value = true;
    reconnecting.value = false;

    const msgIndex = p.messages.value.length;
    p.messages.value.push({ id: null, role: 'agent', segments: [], recall: null, recallOpen: false });
    const idempotencyKey = newIdempotencyKey();
    try {
      const response = await submitResumableRun(idempotencyKey, {
        message: message,
        resumeId: p.resumeId.value || null,
        recall: resolveRecallFlag(p.ragEnabled.value, p.ragRecall.value),
        ...(p.subAgentTargets.value.length
          ? { subAgents: p.subAgentTargets.value.map(target => ({ ...target })) }
          : {}),
      });
      if (!response.ok) {
        let error: { message?: string; code?: string } = {};
        try { error = await response.json(); } catch (e) { error = {}; }
        throw new Error(error.message || error.code || ('HTTP ' + response.status));
      }
      const submitted: { runId: string; status?: string } = await response.json();
      p.subAgentTargets.value = [];
      activeRunId.value = submitted.runId;
      runStatus.value = submitted.status || 'PENDING';
      lastAppliedEventSeq.value = 0;
      const liveMessage = p.messages.value[msgIndex];
      if (liveMessage && liveMessage.role === 'agent') {
        liveMessage.runId = submitted.runId;
      }
      await saveRunMarker({ startedAt: Date.now() });
      subscribeResumableRun(submitted.runId, 0, msgIndex, false);
      p.emit('refresh-history');
    } catch (e) {
      p.sending.value = false;
      reconnecting.value = false;
      p.messages.value.splice(msgIndex, 1);
      await p.reloadMessages();
      ElMessage.error('发送失败: ' + ((e as Error).message || String(e)));
    }
  }

  const sendMessageStream = () => sendMessageResumable();

  const attachRun = async (runId: string, status?: string) => {
    if (!runId) return;
    resetRunState();
    activeRunId.value = runId;
    runStatus.value = status || 'PENDING';
    lastAppliedEventSeq.value = 0;
    p.sending.value = true;
    reconnecting.value = false;
    await p.reloadMessages();
    const msgIndex = p.messages.value.length;
    p.messages.value.push({ id: null, role: 'agent', runId, segments: [], recall: null, recallOpen: false });
    await saveRunMarker({ startedAt: Date.now() });
    subscribeResumableRun(runId, 0, msgIndex, false);
    p.emit('refresh-history');
  };

  // 供 clearConversation 调用:重置 run 状态 + 关闭 SSE 连接
  const resetRunState = () => {
    if (currentES) { currentES.close(); currentES = null; }
    activeRunId.value = '';
    runStatus.value = '';
    lastAppliedEventSeq.value = 0;
    reconnecting.value = false;
  };

  return {
    activeRunId, runStatus, lastAppliedEventSeq, reconnecting,
    restoreActiveRun, attachRun, sendMessageStream, resetRunState,
  };
}
