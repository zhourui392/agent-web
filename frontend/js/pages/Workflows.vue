<template>
  <el-container class="wf-page">
    <el-header height="52px" class="wf-header">
      <div class="wf-header-left">
        <a href="/index.html" class="wf-back-link" data-test="workflows-back-chat">
          <el-icon><arrow-left /></el-icon>
          <span>返回对话</span>
        </a>
        <div class="wf-divider"></div>
        <span class="aw-brand-mark" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M12 3l8 4.5v9L12 21l-8-4.5v-9L12 3z" />
            <path d="M12 12l8-4.5M12 12v9M12 12L4 7.5" />
          </svg>
        </span>
        <strong class="wf-brand-title">并行任务收件箱</strong>
        <el-tag
          v-if="streamStatus === 'open'"
          size="small"
          type="success"
          effect="plain"
          data-test="inbox-stream-status"
        >
          SSE 已连接
        </el-tag>
        <el-tag
          v-else-if="streamStatus === 'reconnecting'"
          size="small"
          type="warning"
          effect="plain"
          data-test="inbox-stream-status"
        >
          重连中…
        </el-tag>
      </div>

      <div class="wf-header-right">
        <el-switch
          v-if="isAdmin"
          v-model="adminScopeAll"
          active-text="全部用户"
          inactive-text="仅我的"
          data-test="inbox-scope-switch"
          @change="loadPlans"
        />
        <a v-if="isAdmin" href="/admin/lane-services.html" class="wf-nav-link" data-test="inbox-admin-lanes-link">
          Lane 服务配置
        </a>
        <el-button size="small" :loading="loading" data-test="inbox-refresh-btn" @click="loadPlans">
          <el-icon><refresh /></el-icon>
          <span>刷新</span>
        </el-button>
        <el-button
          type="primary"
          size="small"
          :disabled="featureDisabled"
          data-test="workflow-create-btn"
          @click="createDialogVisible = true"
        >
          <el-icon><plus /></el-icon>
          <span>新建任务</span>
        </el-button>
        <button
          type="button"
          class="theme-toggle-btn"
          :aria-label="isDark ? '切换为浅色模式' : '切换为深色模式'"
          @click="toggleTheme"
        >
          <el-icon size="16">
            <sunny v-if="isDark" />
            <moon v-else />
          </el-icon>
        </button>
      </div>
    </el-header>

    <el-main class="wf-main">
      <el-alert
        v-if="featureDisabled"
        type="warning"
        show-icon
        :closable="false"
        title="并行状态机编排功能当前未启用（503/404）"
        description="请联系管理员启用后端编排特性开关后刷新页面。"
        data-test="workflows-disabled-alert"
      />

      <template v-else>
        <!-- 四桶视图筛选栏 -->
        <div class="wf-bucket-bar" role="tablist" aria-label="任务状态分桶">
          <button
            v-for="tab in bucketTabs"
            :key="tab.key"
            type="button"
            class="wf-bucket-tab"
            :class="{ 'is-active': activeBucket === tab.key }"
            :data-test="'bucket-tab-' + tab.key"
            @click="selectBucket(tab.key)"
          >
            <span class="wf-bucket-label">{{ tab.label }}</span>
            <span class="wf-bucket-count" :class="'is-' + tab.tone">{{ tab.count }}</span>
          </button>
        </div>

        <el-alert
          v-if="loadError"
          type="error"
          show-icon
          :closable="false"
          :title="loadError"
          class="wf-error-alert"
        />

        <div v-loading="loading" class="wf-list-wrap">
          <el-empty
            v-if="!loading && visiblePlans.length === 0"
            description="当前分桶暂无并行任务"
            :image-size="64"
            data-test="inbox-empty"
          />

          <div v-else class="wf-plan-grid">
            <article
              v-for="item in visiblePlans"
              :key="item.id"
              class="wf-plan-card"
              data-test="workflow-plan-row"
              :data-plan-id="item.id"
              @click="openPlanDetail(item.id)"
            >
              <div class="wf-plan-head">
                <div class="wf-plan-title-wrap">
                  <strong class="wf-plan-title">{{ item.title || item.id }}</strong>
                  <el-tag size="small" :type="stateMeta(item.workflowState).tone">
                    {{ stateMeta(item.workflowState).label }}
                  </el-tag>
                  <el-tag size="small" type="info" effect="plain">
                    {{ policyLabel(item.hitlPolicy) }}
                  </el-tag>
                </div>
                <span class="wf-plan-time">{{ formatTime(item.updatedAt) }}</span>
              </div>

              <div class="wf-plan-meta">
                <span class="wf-mono">{{ item.id }}</span>
                <span v-if="item.vibeTag" class="wf-plan-lane">
                  slot {{ item.slot ?? '?' }} · {{ item.vibeTag }}
                </span>
                <el-tag
                  v-if="item.conflictWarnings && item.conflictWarnings.length"
                  size="small"
                  type="warning"
                  effect="plain"
                >
                  {{ item.conflictWarnings.length }} 条冲突预警
                </el-tag>
              </div>

              <p v-if="item.lastErrorSummary" class="wf-plan-error">
                {{ item.lastErrorSummary }}
              </p>

              <workflow-stage-progress
                :workflow-state="item.workflowState"
                :design-required="item.designRequired !== false"
              />
            </article>
          </div>
        </div>
      </template>
    </el-main>

    <workflow-create-dialog
      ref="createDialogRef"
      v-model:visible="createDialogVisible"
      :submitting="createSubmitting"
      @submit="handleCreatePlan"
    />

    <workflow-detail-drawer
      v-model:visible="drawerVisible"
      :loading="detailLoading"
      :action-busy="actionBusy"
      :plan="selectedPlan"
      :stream-status="detailStreamStatus"
      @submit-clarification="handleClarify"
      @design-decision="handleDesignDecision"
      @resume-intervention="handleResume"
      @complete="handleComplete"
      @cancel="handleCancel"
    />
  </el-container>
</template>

<script>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { ElMessage } from 'element-plus';
import { useTheme } from '../composables/useTheme.js';
import { useAuth } from '../composables/useAuth.js';
import { ApiError } from '../api/client.js';
import {
  cancelWorkflowPlan,
  completeWorkflowPlan,
  createWorkflowPlan,
  decideWorkflowDesign,
  getWorkflowPlan,
  listWorkflowPlans,
  openWorkflowInboxStream,
  openWorkflowPlanStream,
  resumeWorkflowIntervention,
  submitWorkflowClarification,
} from '../api/workflow.js';
import {
  createCursorTracker,
  createInboxCursorTracker,
  filterPlansByBucket,
  formatWorkflowTimestamp,
  hitlPolicyLabel,
  reduceWorkflowDetailEvent,
  reduceWorkflowInboxEvent,
  workflowStateMeta,
} from '../lib/workflow-inbox-state.js';
import WorkflowStageProgress from '../components/workflows/WorkflowStageProgress.vue';
import WorkflowCreateDialog from '../components/workflows/WorkflowCreateDialog.vue';
import WorkflowDetailDrawer from '../components/workflows/WorkflowDetailDrawer.vue';

export default {
  name: 'WorkflowsPage',
  components: {
    WorkflowStageProgress,
    WorkflowCreateDialog,
    WorkflowDetailDrawer,
  },
  setup() {
    const { isDark, toggleTheme } = useTheme();
    const { isAdmin, initAuth } = useAuth();

    const loading = ref(false);
    const loadError = ref('');
    const featureDisabled = ref(false);
    const adminScopeAll = ref(false);
    const activeBucket = ref('ACTION_REQUIRED');
    const counts = ref({ actionRequired: 0, running: 0, review: 0, archived: 0 });
    const items = ref([]);
    const streamStatus = ref('');

    const createDialogVisible = ref(false);
    const createSubmitting = ref(false);
    const createDialogRef = ref(null);

    const drawerVisible = ref(false);
    const detailLoading = ref(false);
    const actionBusy = ref(false);
    const selectedPlan = ref(null);
    const detailStreamStatus = ref('');

    const inboxCursor = createInboxCursorTracker();
    const detailCursor = createCursorTracker(0);
    let inboxStream = null;
    let detailStream = null;

    const totalCount = computed(
      () =>
        (counts.value.actionRequired || 0)
        + (counts.value.running || 0)
        + (counts.value.review || 0)
        + (counts.value.archived || 0),
    );

    const bucketTabs = computed(() => [
      { key: 'ACTION_REQUIRED', label: '待拍板', count: counts.value.actionRequired || 0, tone: 'warning' },
      { key: 'RUNNING', label: '运行中', count: counts.value.running || 0, tone: 'primary' },
      { key: 'REVIEW', label: '待验收', count: counts.value.review || 0, tone: 'success' },
      { key: 'ARCHIVED', label: '已归档', count: counts.value.archived || 0, tone: 'info' },
      { key: 'ALL', label: '全部', count: totalCount.value, tone: 'info' },
    ]);

    const visiblePlans = computed(() => filterPlansByBucket(items.value, activeBucket.value));

    function closeDetailStream() {
      if (detailStream) {
        detailStream.close();
        detailStream = null;
      }
      detailStreamStatus.value = '';
    }

    function connectInboxStream() {
      if (inboxStream) {
        inboxStream.close();
        inboxStream = null;
      }
      inboxStream = openWorkflowInboxStream({
        onStatusChange: (status) => {
          streamStatus.value = status;
        },
        onEvent: (envelope) => {
          const next = reduceWorkflowInboxEvent(
            { counts: counts.value, items: items.value },
            envelope,
            inboxCursor,
          );
          counts.value = next.counts;
          items.value = next.items;
        },
      });
    }

    async function syncPlanDetailSilently(planId) {
      try {
        const detail = await getWorkflowPlan(planId);
        if (selectedPlan.value && selectedPlan.value.id === planId) {
          selectedPlan.value = detail;
        }
      } catch {
        // Ignore transient sync errors; SSE or next manual action will refresh.
      }
    }

    function connectPlanStream(planId, initialSeq) {
      closeDetailStream();
      detailCursor.reset(initialSeq || 0);
      detailStream = openWorkflowPlanStream(planId, {
        lastEventId: detailCursor.lastSeq,
        onStatusChange: (status) => {
          detailStreamStatus.value = status;
        },
        onEvent: (envelope) => {
          if (!selectedPlan.value || selectedPlan.value.id !== planId) return;
          const prevState = selectedPlan.value.workflowState;
          const res = reduceWorkflowDetailEvent(selectedPlan.value, envelope, detailCursor);
          if (res.applied) {
            selectedPlan.value = res.detail;
            if (res.inboxCounts) {
              counts.value = res.inboxCounts;
            }
            const shouldRefresh = res.detail.workflowState !== prevState
              || envelope.eventType === 'workflow_clarification_requested'
              || envelope.eventType === 'workflow_design_ready'
              || envelope.eventType === 'workflow_report_ready';
            if (shouldRefresh) {
              syncPlanDetailSilently(planId);
            }
          }
        },
      });
    }

    async function loadPlans() {
      loading.value = true;
      loadError.value = '';
      try {
        const res = await listWorkflowPlans({
          bucket: 'ALL',
          limit: 100,
          scope: isAdmin.value && adminScopeAll.value ? 'all' : 'mine',
        });
        featureDisabled.value = false;
        counts.value = res.counts || { actionRequired: 0, running: 0, review: 0, archived: 0 };
        items.value = Array.isArray(res.items) ? res.items : [];
      } catch (err) {
        if (err instanceof ApiError && (err.status === 503 || err.status === 404)) {
          featureDisabled.value = true;
          return;
        }
        loadError.value = err instanceof Error ? err.message : '加载任务列表失败';
      } finally {
        loading.value = false;
      }
    }

    function selectBucket(bucket) {
      activeBucket.value = bucket;
    }

    async function openPlanDetail(planId) {
      drawerVisible.value = true;
      detailLoading.value = true;
      closeDetailStream();
      try {
        const detail = await getWorkflowPlan(planId);
        selectedPlan.value = detail;
        connectPlanStream(planId, detail.lastEventSeq || 0);
      } catch (err) {
        selectedPlan.value = null;
        ElMessage.error(err instanceof Error ? err.message : '加载任务详情失败');
      } finally {
        detailLoading.value = false;
      }
    }

    async function handleCreatePlan(payload) {
      createSubmitting.value = true;
      try {
        const created = await createWorkflowPlan(payload);
        ElMessage.success('并行任务已创建');
        createDialogVisible.value = false;
        createDialogRef.value?.reset?.();
        await loadPlans();
        activeBucket.value = 'RUNNING';
        if (created?.id) {
          await openPlanDetail(created.id);
        }
      } catch (err) {
        ElMessage.error(err instanceof Error ? err.message : '创建任务失败');
      } finally {
        createSubmitting.value = false;
      }
    }

    async function runDetailAction(fn, successMsg) {
      if (!selectedPlan.value) return;
      actionBusy.value = true;
      const planId = selectedPlan.value.id;
      try {
        const res = await fn(planId);
        ElMessage.success(successMsg);
        await Promise.all([loadPlans(), openPlanDetail(planId)]);
        if (res && Array.isArray(res.mergeResults) && selectedPlan.value) {
          selectedPlan.value = { ...selectedPlan.value, mergeResults: res.mergeResults };
        }
      } catch (err) {
        if (err instanceof ApiError && err.status === 409) {
          ElMessage.warning(err.message || '状态或版本已变更，已自动刷新详情');
          await Promise.all([loadPlans(), openPlanDetail(planId)]);
          return;
        }
        ElMessage.error(err instanceof Error ? err.message : '操作失败');
      } finally {
        actionBusy.value = false;
      }
    }

    function handleClarify(payload) {
      return runDetailAction(
        (id) => submitWorkflowClarification(id, payload),
        '已提交澄清答复，状态机已恢复',
      );
    }

    function handleDesignDecision(payload) {
      const { action, ...body } = payload;
      return runDetailAction(
        (id) => decideWorkflowDesign(id, action, body),
        action === 'approve' ? '方案已批准，正在拆分任务单元' : '方案已驳回，等待重新设计',
      );
    }

    function handleResume(payload) {
      return runDetailAction(
        (id) => resumeWorkflowIntervention(id, payload),
        '已提交人工恢复指令',
      );
    }

    function handleComplete(payload) {
      const msg = payload.mode === 'MERGE_TO_BASE'
        ? '已完成本地 --no-ff 合入（未执行 push）'
        : payload.mode === 'REWORK'
          ? '已打回返工'
          : '已保留分支并完成收口';
      return runDetailAction((id) => completeWorkflowPlan(id, payload), msg);
    }

    function handleCancel(payload) {
      return runDetailAction(
        (id) => cancelWorkflowPlan(id, payload),
        '任务已终止',
      );
    }

    onMounted(async () => {
      const authed = await initAuth();
      if (!authed) return;
      await loadPlans();
      if (!featureDisabled.value) {
        connectInboxStream();
        const params = new URLSearchParams(window.location.search);
        const deepLinkPlanId = params.get('planId');
        if (deepLinkPlanId) {
          await openPlanDetail(deepLinkPlanId);
        }
      }
    });

    onBeforeUnmount(() => {
      if (inboxStream) inboxStream.close();
      closeDetailStream();
    });

    return {
      isDark,
      toggleTheme,
      isAdmin,
      loading,
      loadError,
      featureDisabled,
      adminScopeAll,
      activeBucket,
      bucketTabs,
      visiblePlans,
      streamStatus,
      createDialogVisible,
      createSubmitting,
      createDialogRef,
      drawerVisible,
      detailLoading,
      actionBusy,
      selectedPlan,
      detailStreamStatus,
      loadPlans,
      selectBucket,
      openPlanDetail,
      handleCreatePlan,
      handleClarify,
      handleDesignDecision,
      handleResume,
      handleComplete,
      handleCancel,
      stateMeta: workflowStateMeta,
      policyLabel: hitlPolicyLabel,
      formatTime: formatWorkflowTimestamp,
    };
  },
};
</script>

<style scoped>
.wf-page {
  height: 100vh;
  background: var(--aw-bg-canvas);
}
.wf-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 0 18px;
  background: var(--aw-bg-surface);
  border-bottom: 1px solid var(--aw-border-subtle);
}
.wf-header-left,
.wf-header-right {
  display: flex;
  align-items: center;
  gap: 10px;
}
.wf-back-link,
.wf-nav-link {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 13px;
  color: var(--aw-text-secondary);
  text-decoration: none;
}
.wf-back-link:hover,
.wf-nav-link:hover {
  color: var(--aw-text-primary);
}
.wf-divider {
  width: 1px;
  height: 18px;
  background: var(--aw-border);
}
.wf-brand-title {
  font-size: 14.5px;
  color: var(--aw-text-primary);
}
.wf-main {
  max-width: 1120px;
  width: 100%;
  margin: 0 auto;
  padding: 20px;
  display: grid;
  gap: 16px;
  align-content: start;
}
.wf-bucket-bar {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}
.wf-bucket-tab {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 8px 14px;
  border-radius: var(--aw-radius-md);
  border: 1px solid var(--aw-border);
  background: var(--aw-bg-surface);
  color: var(--aw-text-secondary);
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  transition: border-color 0.15s var(--aw-ease), background-color 0.15s var(--aw-ease);
}
.wf-bucket-tab:hover {
  border-color: var(--aw-border-strong);
  color: var(--aw-text-primary);
}
.wf-bucket-tab.is-active {
  border-color: var(--aw-primary);
  background: var(--aw-primary-soft);
  color: var(--aw-text-primary);
  font-weight: 600;
}
.wf-bucket-count {
  min-width: 20px;
  padding: 1px 6px;
  border-radius: 999px;
  font-size: 11.5px;
  font-family: var(--aw-font-mono);
  background: var(--aw-bg-subtle);
  color: var(--aw-text-secondary);
}
.wf-bucket-count.is-warning {
  background: var(--aw-warning-soft);
  color: var(--aw-warning);
}
.wf-bucket-count.is-success {
  background: var(--aw-success-soft);
  color: var(--aw-success);
}
.wf-bucket-count.is-primary {
  background: var(--aw-accent-soft);
  color: var(--aw-accent);
}
.wf-plan-grid {
  display: grid;
  gap: 12px;
}
.wf-plan-card {
  padding: 14px 16px;
  border: 1px solid var(--aw-border);
  border-radius: var(--aw-radius-md);
  background: var(--aw-bg-surface);
  display: grid;
  gap: 10px;
  cursor: pointer;
  transition: border-color 0.15s var(--aw-ease), box-shadow 0.15s var(--aw-ease);
}
.wf-plan-card:hover {
  border-color: var(--aw-accent);
  box-shadow: var(--aw-shadow-sm);
}
.wf-plan-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
}
.wf-plan-title-wrap {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.wf-plan-title {
  font-size: 14.5px;
  color: var(--aw-text-primary);
}
.wf-plan-time {
  font-size: 12px;
  color: var(--aw-text-tertiary);
}
.wf-plan-meta {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  font-size: 12px;
  color: var(--aw-text-tertiary);
}
.wf-plan-lane {
  font-family: var(--aw-font-mono);
  color: var(--aw-accent);
}
.wf-plan-error {
  margin: 0;
  font-size: 12.5px;
  color: var(--aw-danger);
}
.wf-mono {
  font-family: var(--aw-font-mono);
}
.wf-error-alert {
  margin-bottom: 4px;
}
</style>
