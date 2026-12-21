<!--
  WorkflowDraftCard — 对话内并行任务草案确认卡

  渲染模型输出的 workflow-plan-draft 代码块，支持展开编辑参数、
  一键确认创建并启动状态机，并在创建后展示状态与收件箱直达链接。

  @author alex
  @since 2026-12-21
-->
<template>
  <section class="wf-draft-card" data-test="workflow-draft-card">
    <header class="wf-draft-head">
      <div class="wf-draft-title-row">
        <span class="wf-draft-badge">并行任务草案</span>
        <strong class="wf-draft-title">{{ editable.title || draft.title }}</strong>
        <el-tag v-if="createdPlan" size="small" :type="stateMeta.tone" data-test="workflow-draft-status">
          {{ stateMeta.label }}
        </el-tag>
        <el-tag v-else size="small" type="info" effect="plain">待确认</el-tag>
      </div>
      <el-button
        v-if="!createdPlan"
        size="small"
        text
        type="primary"
        :disabled="Boolean(streaming || submitting)"
        data-test="workflow-draft-edit-toggle"
        @click="editing = !editing"
      >
        {{ editing ? '收起参数' : '调整参数' }}
      </el-button>
    </header>

    <p v-if="!editing && editable.rationale" class="wf-draft-rationale">
      建议原因：{{ editable.rationale }}
    </p>

    <div v-if="!editing" class="wf-draft-summary">
      <p class="wf-draft-requirement">{{ editable.requirementText }}</p>
      <div class="wf-draft-meta">
        <span>策略：<strong>{{ policyLabel }}</strong></span>
        <span v-if="editable.forceDesign">强制方案：<strong>是</strong></span>
        <span v-if="effectiveWorkspaceRoot" class="wf-draft-path" :title="effectiveWorkspaceRoot">
          工作区：<code>{{ effectiveWorkspaceRoot }}</code>
        </span>
      </div>
      <div v-if="editable.targetServices.length" class="wf-draft-services">
        <span class="wf-draft-services-label">目标服务：</span>
        <el-tag
          v-for="svc in editable.targetServices"
          :key="svc"
          size="small"
          effect="plain"
        >
          {{ svc }}
        </el-tag>
      </div>
    </div>

    <el-form v-else label-position="top" size="small" class="wf-draft-form">
      <el-form-item label="任务标题（≤ 120 字符）" required>
        <el-input v-model="editable.title" maxlength="120" show-word-limit data-test="workflow-draft-title-input" />
      </el-form-item>
      <el-form-item label="需求描述（≤ 8000 字符）" required>
        <el-input
          v-model="editable.requirementText"
          type="textarea"
          :rows="4"
          maxlength="8000"
          show-word-limit
          data-test="workflow-draft-req-input"
        />
      </el-form-item>
      <el-form-item label="目标工作区根目录（留空使用当前会话目录）">
        <el-input v-model="editable.workspaceRoot" :placeholder="defaultWorkspaceRoot || '默认工作区'" />
      </el-form-item>
      <el-form-item label="目标服务 ID（逗号或换行分隔）">
        <el-input v-model="servicesInput" placeholder="例如：vv-order-service, vv-web-console" />
      </el-form-item>
      <div class="wf-draft-form-row">
        <el-form-item label="人工介入策略" style="flex: 1;">
          <el-radio-group v-model="editable.hitlPolicy">
            <el-radio-button value="TIERED">分级介入</el-radio-button>
            <el-radio-button value="AUTO">自动推进</el-radio-button>
            <el-radio-button value="CONSERVATIVE">保守确认</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="强制输出方案">
          <el-switch v-model="editable.forceDesign" active-text="禁止豁免" inactive-text="默认" />
        </el-form-item>
      </div>
    </el-form>

    <el-alert
      v-if="errorMessage"
      type="error"
      show-icon
      :closable="false"
      :title="errorMessage"
      class="wf-draft-error"
      data-test="workflow-draft-error"
    />

    <footer class="wf-draft-footer">
      <template v-if="createdPlan">
        <span class="wf-draft-created-id">已创建：<code>{{ createdPlan.id }}</code></span>
        <a
          :href="`/workflows.html?planId=${encodeURIComponent(createdPlan.id)}`"
          class="wf-draft-link"
          data-test="workflow-draft-open-link"
        >
          在并行任务中查看 →
        </a>
      </template>
      <template v-else>
        <span class="wf-draft-hint">点击确认后才会在后台创建并启动状态机</span>
        <el-button
          type="primary"
          size="small"
          :loading="Boolean(submitting)"
          :disabled="Boolean(streaming || !canConfirm)"
          data-test="workflow-draft-confirm-btn"
          @click="onConfirm"
        >
          确认创建并启动
        </el-button>
      </template>
    </footer>
  </section>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue';
import {
  hitlPolicyLabel,
  workflowStateMeta,
  type WorkflowHitlPolicy,
  type WorkflowState,
} from '../../lib/workflow-inbox-state.js';
import type { WorkflowDraftCardData } from '../../lib/workflow-draft-card.js';

interface CreatedPlanSnapshot {
  id: string;
  workflowState: WorkflowState;
}

const props = defineProps<{
  draft: WorkflowDraftCardData;
  defaultWorkspaceRoot?: string;
  createdPlan?: CreatedPlanSnapshot | null;
  submitting?: boolean;
  streaming?: boolean;
  errorMessage?: string;
}>();

const emit = defineEmits<{
  (e: 'confirm', draft: WorkflowDraftCardData): void;
}>();

const editing = ref(false);
const editable = reactive<{
  clientRequestId: string;
  title: string;
  requirementText: string;
  workspaceRoot: string;
  targetServices: string[];
  hitlPolicy: WorkflowHitlPolicy;
  forceDesign: boolean;
  rationale: string;
}>({
  clientRequestId: props.draft.clientRequestId,
  title: props.draft.title,
  requirementText: props.draft.requirementText,
  workspaceRoot: props.draft.workspaceRoot,
  targetServices: [...props.draft.targetServices],
  hitlPolicy: props.draft.hitlPolicy,
  forceDesign: props.draft.forceDesign,
  rationale: props.draft.rationale,
});
const servicesInput = ref(props.draft.targetServices.join(', '));

watch(
  () => props.draft,
  (next) => {
    if (editing.value) return;
    editable.clientRequestId = next.clientRequestId;
    editable.title = next.title;
    editable.requirementText = next.requirementText;
    editable.workspaceRoot = next.workspaceRoot;
    editable.targetServices = [...next.targetServices];
    editable.hitlPolicy = next.hitlPolicy;
    editable.forceDesign = next.forceDesign;
    editable.rationale = next.rationale;
    servicesInput.value = next.targetServices.join(', ');
  },
);

const effectiveWorkspaceRoot = computed(
  () => editable.workspaceRoot.trim() || (props.defaultWorkspaceRoot || '').trim(),
);
const policyLabel = computed(() => hitlPolicyLabel(editable.hitlPolicy));
const stateMeta = computed(() => workflowStateMeta(props.createdPlan?.workflowState || 'CREATED'));
const canConfirm = computed(
  () => editable.title.trim().length > 0 && editable.requirementText.trim().length > 0,
);

function parseServices(raw: string): string[] {
  const seen = new Set<string>();
  for (const part of raw.split(/[\n,;，；]/)) {
    const trimmed = part.trim();
    if (trimmed) seen.add(trimmed);
  }
  return Array.from(seen);
}

function onConfirm(): void {
  const targetServices = editing.value ? parseServices(servicesInput.value) : editable.targetServices;
  editable.targetServices = targetServices;
  emit('confirm', {
    clientRequestId: editable.clientRequestId,
    title: editable.title.trim(),
    requirementText: editable.requirementText.trim(),
    workspaceRoot: editable.workspaceRoot.trim(),
    targetServices: [...targetServices],
    hitlPolicy: editable.hitlPolicy,
    forceDesign: Boolean(editable.forceDesign),
    rationale: editable.rationale,
  });
}
</script>

<style scoped>
.wf-draft-card {
  margin: 10px 0;
  padding: 12px 14px;
  border: 1px solid var(--aw-border-subtle, #dcdfe6);
  border-left: 3px solid var(--el-color-primary, #409eff);
  border-radius: 8px;
  background: var(--aw-bg-surface, #ffffff);
  display: grid;
  gap: 8px;
}
.wf-draft-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.wf-draft-title-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  min-width: 0;
}
.wf-draft-badge {
  font-size: 11px;
  font-weight: 600;
  padding: 2px 6px;
  border-radius: 4px;
  color: var(--el-color-primary, #409eff);
  background: var(--el-color-primary-light-9, #ecf5ff);
}
.wf-draft-title {
  font-size: 14px;
  color: var(--aw-text-primary, #1f2328);
}
.wf-draft-rationale {
  margin: 0;
  font-size: 12px;
  color: var(--aw-text-secondary, #57606a);
}
.wf-draft-summary {
  display: grid;
  gap: 6px;
}
.wf-draft-requirement {
  margin: 0;
  font-size: 13px;
  line-height: 1.5;
  white-space: pre-wrap;
  color: var(--aw-text-primary, #1f2328);
}
.wf-draft-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  font-size: 12px;
  color: var(--aw-text-secondary, #57606a);
}
.wf-draft-services {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  font-size: 12px;
  color: var(--aw-text-secondary, #57606a);
}
.wf-draft-form {
  padding-top: 4px;
}
.wf-draft-form-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.wf-draft-error {
  margin-top: 2px;
}
.wf-draft-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding-top: 6px;
  border-top: 1px dashed var(--aw-border-subtle, #e4e7ed);
}
.wf-draft-hint,
.wf-draft-created-id {
  font-size: 12px;
  color: var(--aw-text-secondary, #57606a);
}
.wf-draft-link {
  font-size: 12px;
  font-weight: 600;
  color: var(--el-color-primary, #409eff);
  text-decoration: none;
}
.wf-draft-link:hover {
  text-decoration: underline;
}
</style>
