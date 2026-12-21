<!--
  OrchestrationPlanCard — 主 Agent 任务拆解与串并行阶段看板

  按服务端推导的 stageIndex 纵向渲染并行/串行阶段波次，支持折叠、
  CONFIRM_BEFORE_RUN 人工确认/驳回操作，以及点击步骤定位委派卡片。

  @author zhourui
  @since 2026-12-20
-->
<template>
  <section class="plan-card" data-test="orchestration-plan-card">
    <header class="plan-header" @click="expanded = !expanded">
      <div class="plan-title-row">
        <strong>任务拆解计划 · v{{ plan.revision }}</strong>
        <el-tag
          size="small"
          effect="light"
          :type="approvalMeta.type"
          data-test="plan-approval-badge"
        >
          {{ approvalMeta.label }}
        </el-tag>
        <el-tag
          size="small"
          effect="plain"
          :type="actionHint.type"
          data-test="plan-action-hint"
        >
          {{ actionHint.label }}
        </el-tag>
        <small class="plan-progress">{{ progress.completed }}/{{ progress.total }} 完成</small>
      </div>
      <div class="plan-header-actions">
        <el-button
          v-if="workflowPlanHref"
          size="small"
          link
          type="primary"
          data-test="plan-open-workflow-link"
          @click.stop="onOpenWorkflow"
        >
          并行收件箱
        </el-button>
        <el-button
          v-if="canResume"
          size="small"
          type="primary"
          plain
          :loading="busyAction === 'resume'"
          :disabled="Boolean(busyAction)"
          data-test="plan-resume-btn"
          @click.stop="onResume"
        >
          续跑中断计划
        </el-button>
        <span class="plan-toggle">{{ expanded ? '收起' : '展开' }}</span>
      </div>
    </header>

    <p v-if="plan.summary" class="plan-summary">{{ plan.summary }}</p>
    <p v-if="plan.approvalComment && plan.approvalStatus !== 'PENDING_APPROVAL'" class="plan-comment">
      备注：{{ plan.approvalComment }}
    </p>

    <div v-if="canDecide" class="plan-approval-bar" data-test="plan-approval-bar">
      <el-input
        v-model="decisionComment"
        size="small"
        placeholder="可选备注（驳回时可说明调整要求）"
        data-test="plan-approval-comment"
      />
      <el-button
        size="small"
        type="primary"
        :loading="busyAction === 'approve'"
        :disabled="Boolean(busyAction)"
        data-test="plan-approve-btn"
        @click="onApprove"
      >
        确认执行
      </el-button>
      <el-button
        size="small"
        type="danger"
        plain
        :loading="busyAction === 'reject'"
        :disabled="Boolean(busyAction)"
        data-test="plan-reject-btn"
        @click="onReject"
      >
        驳回调整
      </el-button>
    </div>

    <div v-if="expanded && stages.length" class="plan-stages" data-test="orchestration-plan-stages">
      <div v-for="(stage, idx) in stages" :key="stage.stageIndex" class="plan-stage-wrap">
        <div v-if="idx > 0" class="plan-stage-arrow" aria-hidden="true">↓</div>
        <div class="plan-stage">
          <div class="plan-stage-label">
            阶段 {{ stage.stageIndex }} · {{ stage.mode === 'PARALLEL' ? `并行（${stage.steps.length} 项）` : '串行' }}
          </div>
          <div class="plan-stage-grid" :class="{ 'is-parallel': stage.mode === 'PARALLEL' }">
            <article
              v-for="item in stage.steps"
              :key="item.step.stepId"
              class="plan-step"
              :class="{
                'is-clickable': Boolean(item.delegationId),
                'is-gate': item.step.stepType === 'APPROVAL_GATE',
              }"
              data-test="orchestration-plan-step"
              :data-step-id="item.step.stepId"
              @click="onStepClick(item.delegationId)"
            >
              <div class="plan-step-head">
                <strong class="plan-step-title">{{ item.step.title }}</strong>
                <div class="plan-step-badges">
                  <el-tag
                    v-if="item.step.stepType === 'APPROVAL_GATE'"
                    size="small"
                    effect="plain"
                    type="warning"
                  >
                    门禁
                  </el-tag>
                  <el-tag
                    v-if="item.step.stepType === 'APPROVAL_GATE' && item.checkpoint?.round"
                    size="small"
                    effect="plain"
                    type="info"
                  >
                    第 {{ item.checkpoint.round }} 轮
                  </el-tag>
                  <el-tag size="small" :type="item.statusTone">{{ item.statusLabel }}</el-tag>
                </div>
              </div>
              <div class="plan-step-meta">
                <span class="plan-step-role">@{{ item.step.roleMention }}</span>
                <span v-if="item.sequenceNo != null" class="plan-step-seq">#{{ item.sequenceNo }}</span>
                <span v-if="item.durationLabel" class="plan-step-duration">{{ item.durationLabel }}</span>
                <span v-if="item.attemptCount > 1" class="plan-step-attempt">第 {{ item.attemptCount }} 次尝试</span>
                <span class="plan-step-id">{{ item.step.stepId }}</span>
                <el-button
                  v-if="item.canRetry"
                  link
                  size="small"
                  type="primary"
                  :loading="busyStepKey === stepKey(item.step.stepId, 'retry')"
                  :disabled="Boolean(busyStepKey)"
                  data-test="plan-step-retry-btn"
                  @click.stop="onStepRetry(item.step.stepId)"
                >
                  重试
                </el-button>
              </div>
              <div v-if="item.blockedBy.length" class="plan-step-sub" data-test="plan-step-blocked">
                等待上游：{{ item.blockedBy.join(', ') }}
              </div>
              <div v-if="item.step.dependsOn.length" class="plan-step-sub">
                依赖：{{ item.step.dependsOn.join(', ') }}
              </div>
              <div v-if="item.step.fileScope.length" class="plan-step-sub">
                范围：{{ item.step.fileScope.join(', ') }}
              </div>
              <div v-if="item.step.deniedPaths?.length" class="plan-step-sub plan-step-denied">
                禁改：{{ item.step.deniedPaths.join(', ') }}
              </div>
              <template v-if="item.checkpoint">
                <div v-if="item.checkpoint.summary" class="plan-checkpoint-summary">
                  {{ item.checkpoint.summary }}
                </div>
                <div v-if="item.checkpoint.artifacts.length" class="plan-checkpoint-artifacts">
                  <el-tag
                    v-for="artifact in item.checkpoint.artifacts"
                    :key="artifact"
                    size="small"
                    effect="plain"
                    type="info"
                    class="plan-artifact-chip"
                    data-test="plan-checkpoint-artifact"
                    @click.stop="onPreviewArtifact(artifact)"
                  >
                    {{ artifact }}
                  </el-tag>
                </div>
                <div
                  v-if="item.checkpoint.decisionComment && !item.canDecideCheckpoint"
                  class="plan-step-sub"
                >
                  审批备注：{{ item.checkpoint.decisionComment }}
                </div>
                <div
                  v-if="item.canDecideCheckpoint"
                  class="plan-checkpoint-actions"
                  data-test="plan-step-approval-bar"
                  @click.stop
                >
                  <el-input
                    v-model="stepComments[item.step.stepId]"
                    size="small"
                    placeholder="可选审批意见"
                    data-test="plan-step-comment"
                  />
                  <el-button
                    size="small"
                    type="primary"
                    :loading="busyStepKey === stepKey(item.step.stepId, 'approve')"
                    :disabled="Boolean(busyStepKey)"
                    data-test="plan-step-approve-btn"
                    @click="onStepApprove(item.step.stepId)"
                  >
                    放行下一阶段
                  </el-button>
                  <el-button
                    size="small"
                    type="danger"
                    plain
                    :loading="busyStepKey === stepKey(item.step.stepId, 'reject')"
                    :disabled="Boolean(busyStepKey)"
                    data-test="plan-step-reject-btn"
                    @click="onStepReject(item.step.stepId)"
                  >
                    驳回返工
                  </el-button>
                </div>
              </template>
            </article>
          </div>
        </div>
      </div>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, reactive, ref } from 'vue';
import type { DelegationCardState } from '../../lib/delegation-state.js';
import {
  canDecidePlan,
  canResumePlan,
  computePlanActionHint,
  groupPlanStages,
  planApprovalMeta,
  summarizePlanProgress,
  type OrchestrationPlanView,
} from '../../lib/orchestration-plan-state.js';
import {
  buildWorkflowPlanHref,
  shouldShowWorkflowInboxLink,
  type WorkflowLinkCandidate,
} from '../../lib/workflow-inbox-state.js';

const props = defineProps<{
  plan: OrchestrationPlanView;
  delegations: ReadonlyArray<DelegationCardState>;
  busyAction?: 'approve' | 'reject' | 'resume' | '';
  busyStepKey?: string;
  isRunActive?: boolean;
}>();

const emit = defineEmits<{
  (e: 'approve-plan', payload: { runId: string; comment: string }): void;
  (e: 'reject-plan', payload: { runId: string; comment: string }): void;
  (e: 'approve-plan-step', payload: { runId: string; stepId: string; comment: string }): void;
  (e: 'reject-plan-step', payload: { runId: string; stepId: string; comment: string }): void;
  (e: 'retry-plan-step', payload: { runId: string; stepId: string }): void;
  (e: 'resume-plan', payload: { runId: string }): void;
  (e: 'preview-artifact', payload: { runId: string; path: string; delegationId?: string }): void;
}>();

const expanded = ref(true);
const decisionComment = ref('');
const stepComments = reactive<Record<string, string>>({});

const stages = computed(() => groupPlanStages(props.plan, props.delegations));
const progress = computed(() => summarizePlanProgress(stages.value));
const approvalMeta = computed(() => planApprovalMeta(props.plan.approvalStatus));
const actionHint = computed(() => computePlanActionHint(props.plan, stages.value));
const canDecide = computed(() => canDecidePlan(props.plan));
const canResume = computed(() => canResumePlan(props.plan, stages.value, Boolean(props.isRunActive)));
const workflowPlanHref = computed(() => {
  const candidate = props.plan as unknown as WorkflowLinkCandidate;
  return shouldShowWorkflowInboxLink(candidate) ? buildWorkflowPlanHref(candidate) : '';
});

function onOpenWorkflow(): void {
  if (!workflowPlanHref.value) return;
  window.location.href = workflowPlanHref.value;
}

function stepKey(stepId: string, action: 'approve' | 'reject' | 'retry'): string {
  return `${props.plan.parentRunId}:${stepId}:${action}`;
}

function onApprove(): void {
  emit('approve-plan', { runId: props.plan.parentRunId, comment: decisionComment.value.trim() });
}

function onReject(): void {
  emit('reject-plan', { runId: props.plan.parentRunId, comment: decisionComment.value.trim() });
}

function onStepApprove(stepId: string): void {
  emit('approve-plan-step', {
    runId: props.plan.parentRunId,
    stepId,
    comment: (stepComments[stepId] || '').trim(),
  });
}

function onStepReject(stepId: string): void {
  emit('reject-plan-step', {
    runId: props.plan.parentRunId,
    stepId,
    comment: (stepComments[stepId] || '').trim(),
  });
}

function onStepRetry(stepId: string): void {
  emit('retry-plan-step', { runId: props.plan.parentRunId, stepId });
}

function onResume(): void {
  emit('resume-plan', { runId: props.plan.parentRunId });
}

function onPreviewArtifact(path: string): void {
  emit('preview-artifact', { runId: props.plan.parentRunId, path });
}

function onStepClick(delegationId: string | null): void {
  if (!delegationId) return;
  const el = document.querySelector(`[data-delegation-id="${CSS.escape(delegationId)}"]`);
  if (el && typeof el.scrollIntoView === 'function') {
    el.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
  }
}
</script>

<style scoped>
.plan-card {
  margin: 10px 0;
  padding: 12px 14px;
  border: 1px solid var(--aw-border);
  border-radius: var(--aw-radius-md);
  background: var(--aw-bg-surface);
  display: grid;
  gap: 8px;
}
.plan-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  cursor: pointer;
}
.plan-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.plan-title-row strong {
  font-size: 13px;
  color: var(--aw-text-primary);
}
.plan-progress,
.plan-toggle {
  font-size: 12px;
  color: var(--aw-text-tertiary);
}
.plan-header-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
.plan-summary,
.plan-comment {
  margin: 0;
  font-size: 12.5px;
  color: var(--aw-text-secondary);
}
.plan-approval-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.plan-approval-bar :deep(.el-input) {
  flex: 1;
  min-width: 180px;
}
.plan-stages {
  display: grid;
  gap: 6px;
}
.plan-stage-wrap {
  display: grid;
  gap: 4px;
}
.plan-stage-arrow {
  text-align: center;
  font-size: 12px;
  color: var(--aw-text-tertiary);
  line-height: 1;
}
.plan-stage {
  padding: 8px 10px;
  border-radius: var(--aw-radius-xs);
  background: var(--aw-bg-subtle);
  border: 1px solid var(--aw-border-subtle);
  display: grid;
  gap: 6px;
}
.plan-stage-label {
  font-size: 11px;
  font-weight: 600;
  color: var(--aw-text-tertiary);
}
.plan-stage-grid {
  display: grid;
  gap: 6px;
}
.plan-stage-grid.is-parallel {
  grid-template-columns: repeat(auto-fit, minmax(210px, 1fr));
}
.plan-step {
  padding: 8px 10px;
  border-radius: var(--aw-radius-xs);
  border: 1px solid var(--aw-border);
  background: var(--aw-bg-surface);
  display: grid;
  gap: 4px;
}
.plan-step.is-clickable {
  cursor: pointer;
}
.plan-step.is-clickable:hover {
  border-color: var(--aw-accent);
}
.plan-step-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}
.plan-step-title {
  font-size: 12.5px;
  color: var(--aw-text-primary);
}
.plan-step-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-family: var(--aw-font-mono);
  font-size: 11px;
  color: var(--aw-text-tertiary);
}
.plan-step-role {
  color: var(--aw-accent);
}
.plan-step-sub {
  font-size: 11px;
  color: var(--aw-text-secondary);
  overflow-wrap: anywhere;
}
.plan-step.is-gate {
  border-style: dashed;
  border-color: var(--el-color-warning-light-3);
}
.plan-step-badges {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-wrap: wrap;
}
.plan-step-denied {
  color: var(--el-color-danger);
}
.plan-checkpoint-summary {
  margin-top: 4px;
  font-size: 12px;
  color: var(--aw-text-primary);
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.plan-checkpoint-artifacts {
  display: flex;
  gap: 4px;
  flex-wrap: wrap;
}
.plan-checkpoint-actions {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  margin-top: 4px;
}
.plan-checkpoint-actions :deep(.el-input) {
  flex: 1;
  min-width: 160px;
}
.plan-artifact-chip {
  cursor: pointer;
  font-family: var(--aw-font-mono);
}
.plan-step-duration,
.plan-step-attempt {
  color: var(--aw-text-secondary);
}
</style>
