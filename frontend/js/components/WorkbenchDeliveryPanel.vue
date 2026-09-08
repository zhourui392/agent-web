<template>
  <section
    v-if="visible"
    class="workbench-delivery-panel"
    data-test="workbench-delivery-panel"
  >
    <header class="workbench-delivery-header">
      <div>
        <strong>阶段交付</strong>
        <span v-if="boundLabel" class="workbench-delivery-bound" data-test="workbench-delivery-bound">
          {{ boundLabel }}
        </span>
      </div>
      <el-button
        text
        size="small"
        :loading="loading"
        data-test="workbench-delivery-refresh"
        @click="emit('refresh')"
      >
        刷新
      </el-button>
    </header>

    <el-alert
      v-if="newerCandidateNotice"
      type="info"
      show-icon
      :closable="false"
      :title="newerCandidateNotice"
      data-test="workbench-delivery-newer-candidate"
    />
    <el-alert
      v-if="error"
      type="error"
      show-icon
      :closable="false"
      :title="error"
      data-test="workbench-delivery-error"
    />
    <el-alert
      v-if="conflictMessage"
      type="warning"
      show-icon
      :closable="false"
      :title="conflictMessage"
      data-test="workbench-delivery-conflict"
    >
      <template #default>
        <el-button
          size="small"
          data-test="workbench-delivery-recover"
          @click="emit('recover')"
        >
          从交接记录恢复
        </el-button>
      </template>
    </el-alert>

    <div
      v-if="boundLabel && !candidates.length"
      class="workbench-delivery-bound-card"
      data-test="workbench-delivery-bound-card"
    >
      <p>当前阶段已绑定需求版本。</p>
      <p v-if="boundSummary">{{ boundSummary }}</p>
    </div>

    <div
      v-loading="loading"
      class="workbench-delivery-candidates"
      data-test="workbench-delivery-candidates"
    >
      <article
        v-for="candidate in candidates"
        :key="candidate.candidateId"
        :class="[
          'workbench-delivery-card',
          { selected: candidate.candidateId === selectedCandidateId },
        ]"
        :data-test="'workbench-delivery-candidate-' + candidate.candidateId"
        @click="emit('select-candidate', candidate.candidateId)"
      >
        <div class="workbench-delivery-card-title">
          <strong>{{ candidate.title || candidate.candidateId }}</strong>
          <el-tag size="small" :type="statusTagType(candidate.status)">
            {{ statusLabel(candidate.status) }}
          </el-tag>
          <span class="workbench-delivery-version">v{{ candidate.version }}</span>
        </div>
        <p class="workbench-delivery-summary">
          {{ candidate.summary || '无摘要' }}
        </p>
      </article>
      <el-empty
        v-if="!loading && !candidates.length && !boundLabel"
        description="暂无交付候选；完成阶段运行并产出交付 JSON 后将出现在这里"
      />
    </div>

    <template v-if="selectedCandidate">
      <div
        v-if="readinessGaps.length"
        class="workbench-delivery-gaps"
        data-test="workbench-delivery-gaps"
      >
        <strong>就绪缺项</strong>
        <ul>
          <li v-for="gap in readinessGaps" :key="gap">{{ gap }}</li>
        </ul>
      </div>

      <div
        v-if="openQuestions.length"
        class="workbench-delivery-questions"
        data-test="workbench-delivery-questions"
      >
        <strong>未决问题</strong>
        <ul>
          <li
            v-for="question in openQuestions"
            :key="question.id"
          >
            <el-tag
              size="small"
              :type="question.blocking && question.status === 'OPEN' ? 'danger' : 'info'"
            >
              {{ question.category }} · {{ question.status }}
            </el-tag>
            {{ question.question || question.id }}
          </li>
        </ul>
      </div>

      <div class="workbench-delivery-actions">
        <div class="workbench-delivery-confirm-meta" data-test="workbench-delivery-confirm-meta">
          将确认
          <strong>{{ selectedCandidate.title || selectedCandidate.candidateId }}</strong>
          · 候选版本 v{{ selectedCandidate.version }}
          <template v-if="targetStageLabel">
            → {{ targetStageLabel }}
          </template>
        </div>
        <el-button
          type="primary"
          :loading="confirming"
          :disabled="!canConfirm"
          data-test="workbench-delivery-confirm"
          @click="emit('confirm')"
        >
          确认并进入技术设计
        </el-button>
      </div>
    </template>
  </section>
</template>

<script setup lang="ts">
import type { DeliveryCandidateView } from '../api/workbench-delivery.js';
import {
  candidateStatusLabel,
  type DeliveryOpenQuestion,
} from '../lib/workbench-delivery.js';

defineProps<{
  visible: boolean;
  loading: boolean;
  confirming: boolean;
  error: string;
  conflictMessage: string;
  candidates: DeliveryCandidateView[];
  selectedCandidateId: string | null;
  selectedCandidate: DeliveryCandidateView | null;
  readinessGaps: string[];
  openQuestions: DeliveryOpenQuestion[];
  canConfirm: boolean;
  newerCandidateNotice: string;
  targetStageLabel: string;
  boundLabel: string;
  boundSummary: string;
}>();

const emit = defineEmits<{
  refresh: [];
  recover: [];
  confirm: [];
  'select-candidate': [candidateId: string];
}>();

const statusLabel = candidateStatusLabel;

function statusTagType(status: string): '' | 'success' | 'warning' | 'info' {
  if (status === 'PUBLISHED') return 'success';
  if (status === 'DRAFT') return 'warning';
  return 'info';
}
</script>

<style scoped>
.workbench-delivery-panel {
  display: grid;
  gap: 10px;
  margin: 0 0 12px;
  padding: 12px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 10px;
  background: var(--el-fill-color-blank);
  max-height: min(70vh, 640px);
  overflow-y: auto;
  overscroll-behavior: contain;
}
.workbench-delivery-header,
.workbench-delivery-card-title,
.workbench-delivery-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
.workbench-delivery-header { justify-content: space-between; }
.workbench-delivery-actions {
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  position: sticky;
  bottom: 0;
  padding-top: 4px;
  background: var(--el-fill-color-blank);
}
.workbench-delivery-bound,
.workbench-delivery-version,
.workbench-delivery-confirm-meta,
.workbench-delivery-summary {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.workbench-delivery-candidates {
  display: grid;
  gap: 8px;
  min-height: 40px;
  max-height: 220px;
  overflow-y: auto;
}
.workbench-delivery-card,
.workbench-delivery-bound-card {
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  padding: 10px 12px;
  cursor: pointer;
  background: var(--el-bg-color);
}
.workbench-delivery-card.selected {
  border-color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
}
.workbench-delivery-gaps ul,
.workbench-delivery-questions ul {
  margin: 6px 0 0;
  padding-left: 18px;
}
.workbench-delivery-gaps,
.workbench-delivery-questions {
  font-size: 13px;
  max-height: 180px;
  overflow-y: auto;
}
</style>
