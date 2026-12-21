<template>
  <div class="wf-action-cards">
    <!-- 需求澄清答题卡 -->
    <el-card
      v-if="plan.workflowState === 'WAITING_CLARIFICATION'"
      shadow="never"
      class="wf-card is-warning"
      data-test="clarification-card"
    >
      <template #header>
        <div class="wf-card-header">
          <strong>待回答澄清问题</strong>
          <el-tag size="small" type="warning">零进程挂起等待中</el-tag>
        </div>
      </template>
      <p v-if="plan.clarification?.summary" class="wf-card-desc">
        {{ plan.clarification.summary }}
      </p>
      <div v-if="clarificationQuestions.length === 0" class="wf-card-desc">
        当前暂无结构化问题，请填写补充说明后提交恢复。
      </div>
      <div
        v-for="(q, idx) in clarificationQuestions"
        :key="q.id"
        class="wf-question"
        :data-test="'clarification-question-' + q.id"
      >
        <div class="wf-question-title">
          <span>{{ idx + 1 }}. {{ q.prompt }}</span>
          <el-tag v-if="q.required !== false" size="small" type="danger" effect="plain">必填</el-tag>
        </div>
        <el-radio-group
          v-if="q.options && q.options.length"
          v-model="ensureDraft(q.id).selectedOption"
          class="wf-question-options"
        >
          <el-radio-button v-for="opt in q.options" :key="opt" :value="opt">
            {{ opt }}
          </el-radio-button>
        </el-radio-group>
        <el-input
          v-model="ensureDraft(q.id).freeText"
          type="textarea"
          :rows="2"
          placeholder="可选补充说明或自定义答案"
          :data-test="'clarification-input-' + q.id"
        />
        <div v-if="clarificationErrors[q.id]" class="wf-field-error">
          {{ clarificationErrors[q.id] }}
        </div>
      </div>
      <div class="wf-card-actions">
        <el-button
          type="primary"
          :loading="busy"
          data-test="clarification-submit-btn"
          @click="onSubmitClarification"
        >
          提交答复并继续
        </el-button>
      </div>
    </el-card>

    <!-- 方案审批卡（含 OQ-2 冲突预警与可选等待勾选） -->
    <el-card
      v-else-if="plan.workflowState === 'WAITING_DESIGN_APPROVAL'"
      shadow="never"
      class="wf-card is-warning"
      data-test="design-approval-card"
    >
      <template #header>
        <div class="wf-card-header">
          <strong>方案审批 · 等待拍板</strong>
          <el-tag size="small" type="warning">通过后才会分配 Lane</el-tag>
        </div>
      </template>

      <el-alert
        v-if="conflictWarnings.length > 0"
        type="warning"
        show-icon
        :closable="false"
        class="wf-conflict-alert"
        data-test="conflict-warnings-banner"
        title="检测到与其他活跃 Lane 的文件足迹重叠预警（默认不阻塞，由你拍板）"
      >
        <ul class="wf-warning-list">
          <li v-for="(w, idx) in conflictWarnings" :key="idx">{{ w }}</li>
        </ul>
      </el-alert>

      <div v-if="designArtifacts.length > 0" class="wf-artifact-list">
        <div v-for="art in designArtifacts" :key="art.path" class="wf-artifact-row">
          <span class="wf-artifact-name">{{ art.name || art.stage || '方案工件' }}</span>
          <code class="wf-code">{{ art.path }}</code>
          <span v-if="art.sha256" class="wf-sha">{{ art.sha256.slice(0, 12) }}</span>
        </div>
      </div>

      <el-checkbox
        v-model="waitForConflictLanes"
        class="wf-wait-checkbox"
        data-test="wait-for-conflict-lanes-checkbox"
      >
        等冲突 Lane 结束后自动启动（默认不勾选，立即推进）
      </el-checkbox>

      <el-input
        v-model="designComment"
        type="textarea"
        :rows="2"
        maxlength="1000"
        show-word-limit
        placeholder="审批备注（驳回方案时必填，≤ 1000 字符）"
        data-test="design-comment-input"
      />
      <div v-if="designError" class="wf-field-error">{{ designError }}</div>

      <div class="wf-card-actions">
        <el-button
          type="primary"
          :loading="busy"
          data-test="design-approve-btn"
          @click="onDesignDecision('approve')"
        >
          批准方案并拆任务
        </el-button>
        <el-button
          type="danger"
          plain
          :loading="busy"
          data-test="design-reject-btn"
          @click="onDesignDecision('reject')"
        >
          驳回重写
        </el-button>
      </div>
    </el-card>

    <!-- 待人工介入恢复卡 -->
    <el-card
      v-else-if="plan.workflowState === 'NEEDS_INTERVENTION'"
      shadow="never"
      class="wf-card is-danger"
      data-test="intervention-card"
    >
      <template #header>
        <div class="wf-card-header">
          <strong>需要人工介入处理</strong>
          <el-tag v-if="plan.lastErrorCode" size="small" type="danger">{{ plan.lastErrorCode }}</el-tag>
        </div>
      </template>
      <p class="wf-card-desc">
        {{ plan.lastErrorSummary || '当前任务在执行或重启对账后保守挂起，请确认工作区现场后选择恢复阶段。' }}
      </p>
      <el-form label-position="top" size="small">
        <el-form-item label="恢复目标阶段">
          <el-select v-model="resumeTargetState" style="width: 100%;" data-test="intervention-target-select">
            <el-option label="CLARIFYING（重新澄清需求）" value="CLARIFYING" />
            <el-option label="DESIGNING（重新设计方案）" value="DESIGNING" />
            <el-option label="EXECUTING_UNITS（续跑单元编码）" value="EXECUTING_UNITS" />
            <el-option label="TESTING_VERIFYING（重新分层验证）" value="TESTING_VERIFYING" />
          </el-select>
        </el-form-item>
        <el-form-item label="补充人工指令（可选）">
          <el-input
            v-model="resumeGuidance"
            type="textarea"
            :rows="2"
            placeholder="例如：忽略临时日志冲突，优先修复 OrderService 单测"
            data-test="intervention-guidance-input"
          />
        </el-form-item>
        <el-checkbox v-model="resetRetries" data-test="intervention-reset-retries">
          重置目标阶段打回重试计数
        </el-checkbox>
      </el-form>
      <div class="wf-card-actions">
        <el-button
          type="primary"
          :loading="busy"
          data-test="intervention-resume-btn"
          @click="onResumeIntervention"
        >
          恢复执行
        </el-button>
      </div>
    </el-card>

    <!-- 一页纸验收报告卡（OQ-1） -->
    <el-card
      v-else-if="plan.workflowState === 'READY_FOR_REVIEW'"
      shadow="never"
      class="wf-card is-success"
      data-test="report-acceptance-card"
    >
      <template #header>
        <div class="wf-card-header">
          <strong>一页纸交付验收报告</strong>
          <el-tag size="small" type="success">严禁自动 git push</el-tag>
        </div>
      </template>

      <div class="wf-report-meta">
        <div v-if="reportArtifacts.length > 0" class="wf-artifact-list">
          <div v-for="art in reportArtifacts" :key="art.path" class="wf-artifact-row">
            <span class="wf-artifact-name">{{ art.name || art.stage || '报告' }}</span>
            <code class="wf-code">{{ art.path }}</code>
            <span v-if="art.summary" class="wf-artifact-summary">{{ art.summary }}</span>
          </div>
        </div>
        <div v-if="plan.verificationSummaries && plan.verificationSummaries.length" class="wf-verify-strip">
          <el-tag
            v-for="(v, idx) in plan.verificationSummaries"
            :key="idx"
            size="small"
            :type="v.exitCode === 0 ? 'success' : 'danger'"
            effect="plain"
          >
            {{ v.tier || 'CHECK' }} · exit={{ v.exitCode ?? '—' }}
          </el-tag>
        </div>
      </div>

      <el-checkbox v-model="releaseLane" data-test="complete-release-lane-checkbox">
        收口时同步释放 Lane 槽位与 worktree
      </el-checkbox>

      <el-input
        v-model="completeComment"
        type="textarea"
        :rows="2"
        placeholder="返工要求或验收备注（打回返工时建议填写）"
        data-test="complete-comment-input"
      />

      <div class="wf-card-actions">
        <el-button
          type="primary"
          :loading="busy"
          data-test="complete-keep-branch-btn"
          @click="onKeepBranch"
        >
          保留分支关闭（推荐）
        </el-button>
        <el-button
          type="warning"
          plain
          :loading="busy"
          data-test="complete-merge-btn"
          @click="onMergeToBase"
        >
          本地 --no-ff 合入基线
        </el-button>
        <el-button
          plain
          :loading="busy"
          data-test="complete-rework-btn"
          @click="onRework"
        >
          打回返工
        </el-button>
      </div>
      <div class="wf-oq-hint">
        说明：本地合入仅在当前机器执行 <code>git merge --no-ff</code>，不会执行 <code>git push</code> 或发布动作。
      </div>
    </el-card>

    <!-- 合入结果反馈 -->
    <el-alert
      v-if="plan.mergeResults && plan.mergeResults.length > 0"
      type="info"
      :closable="false"
      show-icon
      title="各仓本地合入结果"
      data-test="merge-results-alert"
    >
      <ul class="wf-warning-list">
        <li v-for="(res, idx) in plan.mergeResults" :key="idx">
          {{ res.serviceId || res.repoPath || 'repo' }} ·
          {{ res.merged ? '已合入 ' + (res.commit || '') : (res.conflict ? '存在冲突' : '未合入') }}
          <span v-if="res.message">（{{ res.message }}）</span>
        </li>
      </ul>
    </el-alert>
  </div>
</template>

<script>
import { computed, reactive, ref, watch } from 'vue';
import { ElMessageBox } from 'element-plus';
import {
  normalizeClarificationQuestions,
  validateClarificationAnswers,
  validateDesignDecision,
} from '../../lib/workflow-inbox-state.js';

export default {
  name: 'WorkflowActionCards',
  props: {
    plan: { type: Object, required: true },
    busy: { type: Boolean, default: false },
  },
  emits: [
    'submit-clarification',
    'design-decision',
    'resume-intervention',
    'complete',
  ],
  setup(props, { emit }) {
    const answerDrafts = reactive({});
    const clarificationErrors = reactive({});

    const waitForConflictLanes = ref(false);
    const designComment = ref('');
    const designError = ref('');

    const resumeTargetState = ref('EXECUTING_UNITS');
    const resumeGuidance = ref('');
    const resetRetries = ref(true);

    const releaseLane = ref(true);
    const completeComment = ref('');

    watch(
      () => props.plan.id,
      () => {
        waitForConflictLanes.value = false;
        designComment.value = '';
        designError.value = '';
        resumeTargetState.value = 'EXECUTING_UNITS';
        resumeGuidance.value = '';
        resetRetries.value = true;
        releaseLane.value = true;
        completeComment.value = '';
        for (const key of Object.keys(answerDrafts)) {
          delete answerDrafts[key];
        }
        for (const key of Object.keys(clarificationErrors)) {
          delete clarificationErrors[key];
        }
      },
    );

    const clarificationQuestions = computed(() => (
      normalizeClarificationQuestions(props.plan.clarification?.questions)
    ));

    const conflictWarnings = computed(() => {
      const list = props.plan.conflictWarnings;
      return Array.isArray(list) ? list : [];
    });

    const designArtifacts = computed(() => {
      const list = props.plan.artifacts || [];
      return list.filter((a) => !a.stage || /DESIGN/i.test(a.stage) || /RESEARCH/i.test(a.stage));
    });

    const reportArtifacts = computed(() => {
      const list = props.plan.artifacts || [];
      const matched = list.filter((a) => /REPORT|VERIFY/i.test(a.stage || '') || /report/i.test(a.path || ''));
      return matched.length > 0 ? matched : list;
    });

    function ensureDraft(questionId) {
      if (!answerDrafts[questionId]) {
        answerDrafts[questionId] = { selectedOption: '', freeText: '' };
      }
      return answerDrafts[questionId];
    }

    function onSubmitClarification() {
      for (const key of Object.keys(clarificationErrors)) {
        delete clarificationErrors[key];
      }
      const questions = clarificationQuestions.value;
      if (questions.length === 0) {
        emit('submit-clarification', {
          expectedVersion: props.plan.version,
          answers: [],
        });
        return;
      }
      const result = validateClarificationAnswers(questions, answerDrafts);
      if (!result.valid) {
        Object.assign(clarificationErrors, result.errors);
        return;
      }
      emit('submit-clarification', {
        expectedVersion: props.plan.version,
        answers: result.payload,
      });
    }

    function onDesignDecision(action) {
      designError.value = '';
      const check = validateDesignDecision(action, designComment.value);
      if (!check.valid) {
        designError.value = check.error;
        return;
      }
      emit('design-decision', {
        action,
        expectedVersion: props.plan.version,
        comment: designComment.value.trim() || undefined,
        waitForConflictLanes: waitForConflictLanes.value,
      });
    }

    function onResumeIntervention() {
      emit('resume-intervention', {
        expectedVersion: props.plan.version,
        targetState: resumeTargetState.value,
        guidance: resumeGuidance.value.trim() || undefined,
        resetRetries: resetRetries.value,
      });
    }

    function onKeepBranch() {
      emit('complete', {
        expectedVersion: props.plan.version,
        mode: 'KEEP_BRANCH',
        releaseLane: releaseLane.value,
        comment: completeComment.value.trim() || undefined,
      });
    }

    async function onMergeToBase() {
      try {
        await ElMessageBox.confirm(
          '确认在本地各仓库顺序执行 git merge --no-ff 合入基线分支？本操作仅修改本地仓库，不会执行 git push 或任何远端发布动作。若主仓存在未提交改动或冲突，后端将返回 409 并保留当前现场。',
          '确认本地合入基线',
          {
            confirmButtonText: '确认本地合入（不 push）',
            cancelButtonText: '取消',
            type: 'warning',
          },
        );
      } catch {
        return;
      }
      emit('complete', {
        expectedVersion: props.plan.version,
        mode: 'MERGE_TO_BASE',
        releaseLane: releaseLane.value,
        comment: completeComment.value.trim() || undefined,
      });
    }

    function onRework() {
      emit('complete', {
        expectedVersion: props.plan.version,
        mode: 'REWORK',
        releaseLane: false,
        comment: completeComment.value.trim() || undefined,
      });
    }

    return {
      answerDrafts,
      clarificationErrors,
      clarificationQuestions,
      conflictWarnings,
      designArtifacts,
      reportArtifacts,
      waitForConflictLanes,
      designComment,
      designError,
      resumeTargetState,
      resumeGuidance,
      resetRetries,
      releaseLane,
      completeComment,
      ensureDraft,
      onSubmitClarification,
      onDesignDecision,
      onResumeIntervention,
      onKeepBranch,
      onMergeToBase,
      onRework,
    };
  },
};
</script>

<style scoped>
.wf-action-cards {
  display: grid;
  gap: 12px;
}
.wf-card.is-warning {
  border-color: var(--aw-warning-border);
}
.wf-card.is-danger {
  border-color: var(--aw-danger-border);
}
.wf-card.is-success {
  border-color: var(--aw-success-border);
}
.wf-card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.wf-card-desc {
  margin: 0 0 10px;
  font-size: 13px;
  color: var(--aw-text-secondary);
}
.wf-question {
  display: grid;
  gap: 6px;
  padding: 10px 0;
  border-bottom: 1px solid var(--aw-border-subtle);
}
.wf-question:last-of-type {
  border-bottom: none;
}
.wf-question-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  font-weight: 500;
  color: var(--aw-text-primary);
}
.wf-question-options {
  flex-wrap: wrap;
}
.wf-conflict-alert {
  margin-bottom: 10px;
}
.wf-warning-list {
  margin: 4px 0 0;
  padding-left: 18px;
  font-size: 12px;
}
.wf-artifact-list {
  display: grid;
  gap: 6px;
  margin-bottom: 10px;
}
.wf-artifact-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 12px;
  padding: 6px 8px;
  border-radius: var(--aw-radius-xs);
  background: var(--aw-bg-subtle);
}
.wf-artifact-name {
  font-weight: 600;
  color: var(--aw-text-primary);
}
.wf-code {
  font-family: var(--aw-font-mono);
  font-size: 11.5px;
  color: var(--aw-text-secondary);
}
.wf-sha {
  font-family: var(--aw-font-mono);
  font-size: 11px;
  color: var(--aw-text-muted);
}
.wf-artifact-summary {
  color: var(--aw-text-secondary);
}
.wf-verify-strip {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}
.wf-wait-checkbox {
  margin: 6px 0 10px;
}
.wf-field-error {
  margin-top: 4px;
  font-size: 12px;
  color: var(--aw-danger);
}
.wf-card-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-top: 12px;
}
.wf-oq-hint {
  margin-top: 8px;
  font-size: 11.5px;
  color: var(--aw-text-tertiary);
}
.wf-oq-hint code {
  font-family: var(--aw-font-mono);
  background: var(--aw-bg-subtle);
  padding: 1px 4px;
  border-radius: 4px;
}
</style>
