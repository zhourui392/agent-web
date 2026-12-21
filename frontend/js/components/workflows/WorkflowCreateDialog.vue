<template>
  <el-dialog
    :model-value="visible"
    title="新建并行交付任务"
    width="620px"
    top="6vh"
    append-to-body
    data-test="workflow-create-dialog"
    @update:model-value="$emit('update:visible', $event)"
  >
    <el-form label-position="top" size="default">
      <el-form-item label="任务标题（≤ 120 字符）" required>
        <el-input
          v-model="form.title"
          maxlength="120"
          show-word-limit
          placeholder="例如：支持订单导出异步化与重试"
          data-test="create-title-input"
        />
        <div v-if="errors.title" class="wf-form-error">{{ errors.title }}</div>
      </el-form-item>

      <el-form-item label="需求描述（≤ 8000 字符）" required>
        <el-input
          v-model="form.requirementText"
          type="textarea"
          :rows="5"
          maxlength="8000"
          show-word-limit
          placeholder="描述业务目标、验收标准、涉及仓或约束条件..."
          data-test="create-requirement-input"
        />
        <div v-if="errors.requirementText" class="wf-form-error">{{ errors.requirementText }}</div>
      </el-form-item>

      <el-form-item label="目标工作区根目录（可选，须命中白名单）">
        <el-input
          v-model="form.workspaceRoot"
          placeholder="留空则使用默认工作区"
          data-test="create-workspace-input"
        />
      </el-form-item>

      <el-form-item label="目标服务 ID 或仓相对路径（可选，逗号或换行分隔）">
        <el-input
          v-model="targetServicesText"
          placeholder="例如：vv-order-service, vv-web-console"
          data-test="create-services-input"
        />
      </el-form-item>

      <div class="wf-create-row">
        <el-form-item label="人工介入策略" style="flex: 1;">
          <el-radio-group v-model="form.hitlPolicy" data-test="create-hitl-policy">
            <el-radio-button value="TIERED">分级介入</el-radio-button>
            <el-radio-button value="AUTO">自动推进</el-radio-button>
            <el-radio-button value="CONSERVATIVE">保守确认</el-radio-button>
          </el-radio-group>
        </el-form-item>

        <el-form-item label="强制输出方案">
          <el-switch
            v-model="form.forceDesign"
            active-text="禁止豁免"
            inactive-text="默认"
            data-test="create-force-design"
          />
        </el-form-item>
      </div>
    </el-form>

    <template #footer>
      <el-button @click="$emit('update:visible', false)">取消</el-button>
      <el-button
        type="primary"
        :loading="submitting"
        data-test="create-submit-btn"
        @click="onSubmit"
      >
        创建并启动状态机
      </el-button>
    </template>
  </el-dialog>
</template>

<script>
import { reactive, ref, watch } from 'vue';
import {
  generateClientRequestId,
  validateCreatePlanForm,
} from '../../lib/workflow-inbox-state.js';

export default {
  name: 'WorkflowCreateDialog',
  props: {
    visible: { type: Boolean, default: false },
    submitting: { type: Boolean, default: false },
  },
  emits: ['update:visible', 'submit'],
  setup(props, { emit }) {
    const form = reactive({
      title: '',
      requirementText: '',
      workspaceRoot: '',
      hitlPolicy: 'TIERED',
      forceDesign: false,
    });
    const targetServicesText = ref('');
    const errors = reactive({});

    watch(
      () => props.visible,
      (open) => {
        if (open) {
          for (const key of Object.keys(errors)) delete errors[key];
        }
      },
    );

    function onSubmit() {
      for (const key of Object.keys(errors)) delete errors[key];
      const check = validateCreatePlanForm(form);
      if (!check.valid) {
        Object.assign(errors, check.errors);
        return;
      }
      const targetServices = targetServicesText.value
        .split(/[\n,;，；]/)
        .map((s) => s.trim())
        .filter(Boolean);
      emit('submit', {
        title: form.title.trim(),
        requirementText: form.requirementText.trim(),
        workspaceRoot: form.workspaceRoot.trim() || undefined,
        targetServices,
        hitlPolicy: form.hitlPolicy,
        forceDesign: form.forceDesign,
        clientRequestId: generateClientRequestId(),
      });
    }

    function reset() {
      form.title = '';
      form.requirementText = '';
      form.workspaceRoot = '';
      form.hitlPolicy = 'TIERED';
      form.forceDesign = false;
      targetServicesText.value = '';
      for (const key of Object.keys(errors)) delete errors[key];
    }

    return { form, targetServicesText, errors, onSubmit, reset };
  },
};
</script>

<style scoped>
.wf-create-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}
.wf-form-error {
  margin-top: 4px;
  font-size: 12px;
  color: var(--aw-danger);
}
</style>
