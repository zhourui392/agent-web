<template>
  <el-drawer
    :model-value="visible"
    size="min(760px, 100%)"
    direction="rtl"
    data-test="workflow-detail-drawer"
    @update:model-value="$emit('update:visible', $event)"
  >
    <template #header>
      <div v-if="plan" class="wf-drawer-header">
        <div class="wf-drawer-title-row">
          <strong class="wf-drawer-title">{{ plan.title || plan.id }}</strong>
          <el-tag size="small" :type="stateMeta.tone" data-test="detail-state-badge">
            {{ stateMeta.label }}
          </el-tag>
          <el-tag size="small" type="info" effect="plain">v{{ plan.version }}</el-tag>
        </div>
        <div class="wf-drawer-meta">
          <span class="wf-mono">{{ plan.id }}</span>
          <span>策略：{{ policyLabel }}</span>
          <span v-if="streamStatus === 'reconnecting'" class="wf-sse-warn">SSE 重连中…</span>
          <span v-else-if="streamStatus === 'open'" class="wf-sse-ok">实时同步</span>
        </div>
      </div>
    </template>

    <div v-if="loading" v-loading="true" style="min-height: 200px;"></div>
    <el-empty v-else-if="!plan" description="未找到任务详情" />
    <div v-else class="wf-drawer-body">
      <!-- Lane Badge -->
      <div v-if="plan.lane" class="wf-lane-badge" data-test="lane-badge">
        <span class="wf-lane-title">Lane</span>
        <el-tag size="small" type="primary" effect="dark" data-test="lane-slot-badge">
          slot {{ plan.lane.slot }}
        </el-tag>
        <el-tag size="small" effect="plain" class="wf-mono" data-test="lane-tag-badge">
          {{ plan.lane.vibeTag }}
        </el-tag>
        <el-tag size="small" :type="laneMeta.tone">
          {{ laneMeta.label }}
        </el-tag>
        <div class="wf-lane-ports" data-test="lane-ports-list">
          <el-tag
            v-for="p in lanePorts"
            :key="p.serviceId"
            size="small"
            type="info"
            effect="plain"
            class="wf-mono"
          >
            {{ p.serviceId }}:{{ p.port }}
          </el-tag>
        </div>
      </div>

      <!-- 冲突预警（详情态非审批页也保留可见） -->
      <el-alert
        v-if="plan.workflowState !== 'WAITING_DESIGN_APPROVAL' && plan.conflictWarnings && plan.conflictWarnings.length"
        type="warning"
        show-icon
        :closable="false"
        title="跨 Lane 文件足迹冲突预警"
        data-test="detail-conflict-warnings"
      >
        <ul class="wf-simple-list">
          <li v-for="(w, idx) in plan.conflictWarnings" :key="idx">{{ w }}</li>
        </ul>
      </el-alert>

      <!-- 状态机阶段进度 -->
      <workflow-stage-progress
        :workflow-state="plan.workflowState"
        :design-required="plan.designRequired !== false"
      />

      <!-- 交互式动作卡 -->
      <workflow-action-cards
        :plan="plan"
        :busy="actionBusy"
        @submit-clarification="$emit('submit-clarification', $event)"
        @design-decision="$emit('design-decision', $event)"
        @resume-intervention="$emit('resume-intervention', $event)"
        @complete="$emit('complete', $event)"
      />

      <!-- 详情页签：单元 DAG / 工件与证据 / 原始需求 -->
      <el-tabs v-model="activeTab" class="wf-detail-tabs">
        <el-tab-pane :label="'任务单元 DAG (' + (plan.units?.length || 0) + ')'" name="dag">
          <el-empty v-if="unitStages.length === 0" description="尚未拆分原子任务单元" :image-size="48" />
          <div v-else class="wf-dag" data-test="unit-dag">
            <div v-for="stage in unitStages" :key="stage.stageIndex" class="wf-dag-stage">
              <div class="wf-dag-stage-head">
                阶段 {{ stage.stageIndex }} · {{ stage.mode === 'PARALLEL' ? '并行' : '串行' }}
              </div>
              <div class="wf-dag-grid" :class="{ 'is-parallel': stage.mode === 'PARALLEL' }">
                <article
                  v-for="item in stage.units"
                  :key="item.unit.unitId"
                  class="wf-unit-card"
                  :data-test="'task-unit-' + item.unit.unitId"
                >
                  <div class="wf-unit-head">
                    <strong>{{ item.unit.title }}</strong>
                    <el-tag size="small" :type="item.tone">{{ item.statusLabel }}</el-tag>
                  </div>
                  <div class="wf-unit-meta">
                    <span class="wf-mono">{{ item.unit.unitId }}</span>
                    <span v-if="item.unit.roleMention">@{{ item.unit.roleMention }}</span>
                    <span v-if="item.unit.exitCode != null">exit={{ item.unit.exitCode }}</span>
                  </div>
                  <div v-if="item.blockedBy.length" class="wf-unit-sub">
                    等待上游：{{ item.blockedBy.join(', ') }}
                  </div>
                  <div v-if="item.unit.fileScope?.length" class="wf-unit-sub">
                    范围：{{ item.unit.fileScope.join(', ') }}
                  </div>
                  <div v-if="item.unit.summary" class="wf-unit-sub">
                    {{ item.unit.summary }}
                  </div>
                </article>
              </div>
            </div>
          </div>
        </el-tab-pane>

        <el-tab-pane :label="'工件与测试证据 (' + (plan.artifacts?.length || 0) + ')'" name="artifacts">
          <el-empty
            v-if="(!plan.artifacts || plan.artifacts.length === 0) && (!plan.verificationSummaries || plan.verificationSummaries.length === 0)"
            description="暂无已校验工件或测试证据"
            :image-size="48"
          />
          <div v-else class="wf-evidence-list" data-test="artifacts-evidence-list">
            <div v-for="art in plan.artifacts" :key="art.path" class="wf-evidence-row">
              <div class="wf-evidence-head">
                <strong>{{ art.name || art.stage || '工件' }}</strong>
                <el-tag v-if="art.stage" size="small" effect="plain">{{ art.stage }}</el-tag>
              </div>
              <div class="wf-mono wf-evidence-path">{{ art.path }}</div>
              <div v-if="art.sha256" class="wf-mono wf-evidence-sha">sha256: {{ art.sha256 }}</div>
              <div v-if="art.summary" class="wf-evidence-summary">{{ art.summary }}</div>
            </div>
            <div
              v-for="(ver, idx) in (plan.verificationSummaries || [])"
              :key="'ver-' + idx"
              class="wf-evidence-row"
            >
              <div class="wf-evidence-head">
                <strong>验证分层 {{ ver.tier || 'CHECK' }}</strong>
                <el-tag size="small" :type="ver.exitCode === 0 ? 'success' : 'danger'">
                  exit={{ ver.exitCode ?? '—' }}
                </el-tag>
              </div>
              <div v-if="ver.summary" class="wf-evidence-summary">{{ ver.summary }}</div>
            </div>
          </div>
        </el-tab-pane>

        <el-tab-pane label="需求与元数据" name="meta">
          <el-descriptions :column="1" border size="small">
            <el-descriptions-item label="任务 ID">{{ plan.id }}</el-descriptions-item>
            <el-descriptions-item label="执行引擎">{{ plan.executionEngine }}</el-descriptions-item>
            <el-descriptions-item label="工作区根目录">{{ plan.workspaceRoot || '默认工作区' }}</el-descriptions-item>
            <el-descriptions-item label="目标服务">
              {{ (plan.targetServices || []).join('、') || '未指定' }}
            </el-descriptions-item>
            <el-descriptions-item label="创建时间">{{ formatTime(plan.createdAt) }}</el-descriptions-item>
            <el-descriptions-item label="更新时间">{{ formatTime(plan.updatedAt) }}</el-descriptions-item>
          </el-descriptions>
          <div class="wf-req-box">
            <div class="wf-req-title">原始需求</div>
            <pre class="wf-req-text">{{ plan.requirementText }}</pre>
          </div>
        </el-tab-pane>
      </el-tabs>

      <!-- 底部操作栏：终止任务 -->
      <div v-if="!isTerminal" class="wf-drawer-footer">
        <el-checkbox v-model="cancelReleaseLane" data-test="cancel-release-lane-checkbox">
          终止时同步释放 Lane（默认保留现场）
        </el-checkbox>
        <el-button
          type="danger"
          plain
          size="small"
          :loading="actionBusy"
          data-test="plan-cancel-btn"
          @click="onCancel"
        >
          终止任务
        </el-button>
      </div>
    </div>
  </el-drawer>
</template>

<script>
import { computed, ref, watch } from 'vue';
import { ElMessageBox } from 'element-plus';
import WorkflowStageProgress from './WorkflowStageProgress.vue';
import WorkflowActionCards from './WorkflowActionCards.vue';
import {
  formatWorkflowTimestamp,
  groupTaskUnitsByStage,
  hitlPolicyLabel,
  workflowStateMeta,
} from '../../lib/workflow-inbox-state.js';
import { formatAllocatedPorts, laneStatusMeta } from '../../lib/lane-services.js';

export default {
  name: 'WorkflowDetailDrawer',
  components: { WorkflowStageProgress, WorkflowActionCards },
  props: {
    visible: { type: Boolean, default: false },
    loading: { type: Boolean, default: false },
    actionBusy: { type: Boolean, default: false },
    plan: { type: Object, default: null },
    streamStatus: { type: String, default: '' },
  },
  emits: [
    'update:visible',
    'submit-clarification',
    'design-decision',
    'resume-intervention',
    'complete',
    'cancel',
  ],
  setup(props, { emit }) {
    const activeTab = ref('dag');
    const cancelReleaseLane = ref(false);

    watch(
      () => props.plan?.id,
      () => {
        cancelReleaseLane.value = false;
      },
    );

    const stateMeta = computed(() => workflowStateMeta(props.plan?.workflowState));
    const policyLabel = computed(() => hitlPolicyLabel(props.plan?.hitlPolicy));
    const unitStages = computed(() => groupTaskUnitsByStage(props.plan?.units || []));
    const laneMeta = computed(() => laneStatusMeta(props.plan?.lane?.status || ''));
    const lanePorts = computed(() => formatAllocatedPorts(props.plan?.lane?.allocatedPorts));
    const isTerminal = computed(() =>
      ['COMPLETED', 'CANCELLED', 'FAILED'].includes(String(props.plan?.workflowState || '')),
    );

    async function onCancel() {
      if (!props.plan) return;
      try {
        await ElMessageBox.confirm(
          cancelReleaseLane.value
            ? '确认终止该任务并释放其 Lane 槽位与 worktree？'
            : '确认终止该任务？默认将保留未合并的 Lane 现场供后续排查。',
          '确认终止任务',
          {
            confirmButtonText: '确认终止',
            cancelButtonText: '取消',
            type: 'warning',
          },
        );
      } catch {
        return;
      }
      emit('cancel', {
        expectedVersion: props.plan.version,
        releaseLane: cancelReleaseLane.value,
      });
    }

    return {
      activeTab,
      cancelReleaseLane,
      stateMeta,
      policyLabel,
      unitStages,
      laneMeta,
      lanePorts,
      isTerminal,
      formatTime: formatWorkflowTimestamp,
      onCancel,
    };
  },
};
</script>

<style scoped>
.wf-drawer-header {
  display: grid;
  gap: 4px;
  min-width: 0;
  padding-right: 12px;
}
.wf-drawer-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.wf-drawer-title {
  font-size: 15px;
  color: var(--aw-text-primary);
}
.wf-drawer-meta {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 12px;
  color: var(--aw-text-tertiary);
}
.wf-sse-ok {
  color: var(--aw-success);
}
.wf-sse-warn {
  color: var(--aw-warning);
}
.wf-drawer-body {
  display: grid;
  gap: 14px;
}
.wf-lane-badge {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  padding: 10px 12px;
  border: 1px solid var(--aw-accent-border);
  border-radius: var(--aw-radius-md);
  background: var(--aw-accent-soft);
}
.wf-lane-title {
  font-size: 12px;
  font-weight: 700;
  color: var(--aw-accent);
}
.wf-lane-ports {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}
.wf-dag {
  display: grid;
  gap: 10px;
}
.wf-dag-stage {
  padding: 10px;
  border: 1px solid var(--aw-border-subtle);
  border-radius: var(--aw-radius-sm);
  background: var(--aw-bg-subtle);
  display: grid;
  gap: 8px;
}
.wf-dag-stage-head {
  font-size: 11.5px;
  font-weight: 600;
  color: var(--aw-text-tertiary);
}
.wf-dag-grid {
  display: grid;
  gap: 8px;
}
.wf-dag-grid.is-parallel {
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
}
.wf-unit-card {
  padding: 8px 10px;
  border: 1px solid var(--aw-border);
  border-radius: var(--aw-radius-xs);
  background: var(--aw-bg-surface);
  display: grid;
  gap: 4px;
}
.wf-unit-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  font-size: 12.5px;
}
.wf-unit-meta {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 11px;
  color: var(--aw-text-tertiary);
}
.wf-unit-sub {
  font-size: 11.5px;
  color: var(--aw-text-secondary);
  overflow-wrap: anywhere;
}
.wf-evidence-list {
  display: grid;
  gap: 8px;
}
.wf-evidence-row {
  padding: 8px 10px;
  border: 1px solid var(--aw-border-subtle);
  border-radius: var(--aw-radius-xs);
  background: var(--aw-bg-subtle);
  display: grid;
  gap: 4px;
}
.wf-evidence-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12.5px;
}
.wf-evidence-path,
.wf-evidence-sha {
  font-size: 11.5px;
  color: var(--aw-text-secondary);
  overflow-wrap: anywhere;
}
.wf-evidence-summary {
  font-size: 12px;
  color: var(--aw-text-primary);
}
.wf-req-box {
  margin-top: 12px;
  padding: 10px 12px;
  border: 1px solid var(--aw-border-subtle);
  border-radius: var(--aw-radius-xs);
  background: var(--aw-bg-subtle);
}
.wf-req-title {
  font-size: 12px;
  font-weight: 600;
  color: var(--aw-text-secondary);
  margin-bottom: 6px;
}
.wf-req-text {
  margin: 0;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  font-family: var(--aw-font-sans);
  font-size: 12.5px;
  color: var(--aw-text-primary);
}
.wf-drawer-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding-top: 12px;
  border-top: 1px solid var(--aw-border-subtle);
}
.wf-simple-list {
  margin: 4px 0 0;
  padding-left: 18px;
  font-size: 12px;
}
.wf-mono {
  font-family: var(--aw-font-mono);
}
</style>
