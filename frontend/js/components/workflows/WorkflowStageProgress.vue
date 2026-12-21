<template>
  <div class="wf-progress" data-test="workflow-stage-progress">
    <div class="wf-progress-head">
      <span class="wf-progress-title">状态机进度 · {{ progress.headline }}</span>
      <span class="wf-progress-pct">{{ progress.percent }}%</span>
    </div>
    <div class="wf-progress-track">
      <div
        v-for="(step, idx) in progress.steps"
        :key="step.key"
        class="wf-step"
        :class="'is-' + step.status"
        :data-test="'stage-step-' + step.key"
        :data-status="step.status"
      >
        <div class="wf-step-bar">
          <span class="wf-step-dot">{{ idx + 1 }}</span>
          <span v-if="idx < progress.steps.length - 1" class="wf-step-line"></span>
        </div>
        <span class="wf-step-label">
          {{ step.label }}
          <em v-if="step.status === 'skipped'" class="wf-step-tag">豁免</em>
        </span>
      </div>
    </div>
  </div>
</template>

<script>
import { computed } from 'vue';
import { buildStageProgress } from '../../lib/workflow-inbox-state.js';

export default {
  name: 'WorkflowStageProgress',
  props: {
    workflowState: { type: String, required: true },
    designRequired: { type: Boolean, default: true },
    lastStageHint: { type: String, default: '' },
  },
  setup(props) {
    const progress = computed(() =>
      buildStageProgress(
        props.workflowState,
        props.designRequired,
        props.lastStageHint || null,
      ),
    );
    return { progress };
  },
};
</script>

<style scoped>
.wf-progress {
  padding: 12px 14px;
  border: 1px solid var(--aw-border-subtle);
  border-radius: var(--aw-radius-md);
  background: var(--aw-bg-subtle);
}
.wf-progress-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
  font-size: 12px;
}
.wf-progress-title {
  font-weight: 600;
  color: var(--aw-text-primary);
}
.wf-progress-pct {
  font-family: var(--aw-font-mono);
  color: var(--aw-text-tertiary);
}
.wf-progress-track {
  display: grid;
  grid-template-columns: repeat(8, minmax(0, 1fr));
  gap: 4px;
}
.wf-step {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}
.wf-step-bar {
  display: flex;
  align-items: center;
}
.wf-step-dot {
  width: 20px;
  height: 20px;
  border-radius: 999px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 10.5px;
  font-weight: 600;
  flex-shrink: 0;
  border: 1px solid var(--aw-border);
  background: var(--aw-bg-surface);
  color: var(--aw-text-tertiary);
}
.wf-step-line {
  flex: 1;
  height: 2px;
  margin-left: 4px;
  background: var(--aw-border);
  border-radius: 2px;
}
.wf-step-label {
  font-size: 11px;
  color: var(--aw-text-tertiary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.wf-step-tag {
  font-style: normal;
  font-size: 10px;
  margin-left: 2px;
  color: var(--aw-text-muted);
}
.wf-step.is-completed .wf-step-dot {
  background: var(--aw-success);
  border-color: var(--aw-success);
  color: #fff;
}
.wf-step.is-completed .wf-step-line {
  background: var(--aw-success);
}
.wf-step.is-completed .wf-step-label {
  color: var(--aw-text-secondary);
}
.wf-step.is-active .wf-step-dot {
  background: var(--aw-accent);
  border-color: var(--aw-accent);
  color: #fff;
}
.wf-step.is-active .wf-step-label {
  color: var(--aw-accent);
  font-weight: 600;
}
.wf-step.is-waiting .wf-step-dot {
  background: var(--aw-warning);
  border-color: var(--aw-warning);
  color: #fff;
}
.wf-step.is-waiting .wf-step-label {
  color: var(--aw-warning);
  font-weight: 600;
}
.wf-step.is-intervention .wf-step-dot,
.wf-step.is-cancelled .wf-step-dot {
  background: var(--aw-danger);
  border-color: var(--aw-danger);
  color: #fff;
}
.wf-step.is-intervention .wf-step-label {
  color: var(--aw-danger);
  font-weight: 600;
}
.wf-step.is-skipped .wf-step-dot {
  background: var(--aw-bg-hover);
  border-style: dashed;
  color: var(--aw-text-muted);
}
@media (max-width: 720px) {
  .wf-progress-track {
    grid-template-columns: repeat(4, minmax(0, 1fr));
    row-gap: 10px;
  }
  .wf-step-line {
    display: none;
  }
}
</style>
