<!--
  DelegationCardList — 动态角色委派协作任务卡片列表

  按 delegationId 展示主 Agent 动态派发的角色任务状态、隔离分支、
  diff 统计、可折叠实时输出以及停止 / 合入 / 丢弃 / 清理操作。

  @author zhourui
  @since 2026-12-19
-->
<template>
  <section class="delegation-card-list" data-test="delegation-card-list">
    <article
      v-for="card in delegations"
      :key="card.delegationId"
      class="delegation-card"
      data-test="delegation-card"
      :data-delegation-id="card.delegationId"
    >
      <header class="delegation-card-header">
        <div class="delegation-identity">
          <strong>{{ card.displayName }}</strong>
          <small>@{{ card.mentionName }} · v{{ card.revision }} · #{{ card.sequenceNo }}</small>
          <el-tag
            v-if="card.planStepId"
            size="small"
            effect="plain"
            type="primary"
            data-test="delegation-plan-step-chip"
          >
            {{ card.planStepId }}
          </el-tag>
          <el-tag
            v-if="card.baseDelegationId"
            size="small"
            effect="plain"
            type="warning"
            data-test="delegation-base-chip"
          >
            接力自 {{ formatUpstreamRef(card.baseDelegationId) }}
          </el-tag>
          <el-tag
            v-if="card.inspectDelegationId"
            size="small"
            effect="plain"
            type="info"
            data-test="delegation-inspect-chip"
          >
            检视 {{ formatUpstreamRef(card.inspectDelegationId) }}
          </el-tag>
          <el-tag v-if="card.resumedFromId" size="small" effect="plain" type="info">续聊</el-tag>
        </div>
        <div class="delegation-badges">
          <el-tag
            size="small"
            effect="plain"
            :type="card.workspaceMode === 'ISOLATED_WRITE' ? 'warning' : 'info'"
            data-test="delegation-workspace-chip"
          >
            {{ workspaceChipLabel(card) }}
          </el-tag>
          <el-tag
            size="small"
            :type="statusMeta(card.status).type"
            data-test="delegation-status-badge"
          >
            {{ statusMeta(card.status).label }}
          </el-tag>
          <el-tag
            v-if="card.workspaceMode === 'ISOLATED_WRITE' && integrationMeta(card)"
            size="small"
            effect="light"
            :type="integrationMeta(card)!.type"
            data-test="delegation-integration-badge"
          >
            {{ integrationMeta(card)!.label }}
          </el-tag>
          <el-tag
            v-if="verificationBadge(card)"
            size="small"
            effect="plain"
            :type="verificationBadge(card)!.type"
            data-test="delegation-verification-badge"
          >
            {{ verificationBadge(card)!.label }}
          </el-tag>
          <el-tag
            v-if="artifactCount(card) > 0"
            size="small"
            effect="plain"
            type="info"
            data-test="delegation-artifacts-badge"
          >
            产物 {{ artifactCount(card) }}
          </el-tag>
        </div>
      </header>

      <div
        v-if="diffSummary(card)"
        class="delegation-diff-row"
        data-test="delegation-diff-summary"
      >
        <div class="delegation-diff-metrics">
          <template v-if="diffSummary(card)!.hasChanges">
            <span>{{ diffSummary(card)!.changedFilesCount }} 个文件</span>
            <span class="diff-add">+{{ diffSummary(card)!.insertions }}</span>
            <span class="diff-del">-{{ diffSummary(card)!.deletions }}</span>
          </template>
          <span v-else class="diff-empty">无代码改动</span>
          <el-tag
            v-if="diffSummary(card)!.dirtyBaselineApplied"
            size="small"
            effect="plain"
            type="warning"
          >
            含未提交基线
          </el-tag>
        </div>
        <div class="delegation-diff-actions">
          <el-button
            v-if="card.worktree && card.cleanupStatus === 'ACTIVE' && diffSummary(card)!.hasChanges"
            link
            size="small"
            type="primary"
            data-test="delegation-open-diff-btn"
            @click="$emit('inspect-delegation-diff', { runId: card.runId, delegationId: card.delegationId })"
          >
            逐文件 Diff
          </el-button>
          <el-button
            v-if="diffSummary(card)!.diffStats.length"
            link
            size="small"
            type="primary"
            @click="toggleDiff(card.delegationId)"
          >
            {{ isDiffExpanded(card.delegationId) ? '收起 diff 摘要' : '查看 diff 摘要' }}
          </el-button>
        </div>
      </div>
      <div
        v-if="diffSummary(card)?.diffStats.length && isDiffExpanded(card.delegationId)"
        class="delegation-diff-detail"
      >
        <div
          v-for="entry in diffSummary(card)!.diffStats"
          :key="entry.repoRelPath"
          class="delegation-diff-repo"
        >
          <small v-if="diffSummary(card)!.repoCount > 1">{{ entry.repoRelPath }}</small>
          <pre>{{ entry.diffStat }}</pre>
        </div>
      </div>

      <div class="delegation-output-section">
        <button
          type="button"
          class="delegation-output-toggle"
          data-test="delegation-output-toggle"
          @click="toggleOutput(card)"
        >
          <span>{{ isOutputExpanded(card) ? '收起输出' : '展开输出' }}</span>
          <small>{{ card.output ? `${card.output.length} 字符` : '暂无输出' }}</small>
        </button>
        <pre
          v-if="isOutputExpanded(card)"
          class="delegation-output"
          data-test="delegation-output"
        >{{ card.output || (isDelegationActive(card.status) ? '等待角色 Agent 输出…' : '（无文本输出）') }}</pre>
      </div>

      <el-alert
        v-if="card.publicError"
        class="delegation-alert"
        type="error"
        :closable="false"
        :title="card.publicError"
      />
      <el-alert
        v-if="card.conflictFiles && card.conflictFiles.length"
        class="delegation-alert"
        type="warning"
        :closable="false"
        data-test="delegation-conflict-alert"
        :title="`存在合并冲突（${card.conflictFiles.length} 个文件）：${card.conflictFiles.join(', ')}`"
      />
      <el-alert
        v-if="card.scopeViolations && card.scopeViolations.length"
        class="delegation-alert"
        type="warning"
        show-icon
        :closable="false"
        data-test="delegation-scope-violation-alert"
        :title="`文件范围越界（${card.scopeViolations.length} 个）：${card.scopeViolations.join(', ')}`"
      />
      <el-alert
        v-if="missingArtifacts(card).length"
        class="delegation-alert"
        type="warning"
        show-icon
        :closable="false"
        data-test="delegation-missing-artifacts-alert"
        :title="`缺少预期产物（${missingArtifacts(card).length} 个）：${missingArtifacts(card).join(', ')}`"
      />
      <div
        v-if="artifactPaths(card).length"
        class="delegation-artifact-row"
        data-test="delegation-artifact-list"
      >
        <small class="delegation-artifact-label">产物：</small>
        <el-tag
          v-for="artifactPath in artifactPaths(card)"
          :key="`${card.delegationId}-${artifactPath}`"
          size="small"
          effect="plain"
          type="info"
          class="delegation-artifact-chip"
          data-test="delegation-artifact-chip"
          @click="$emit('preview-artifact', { runId: card.runId, path: artifactPath, delegationId: card.delegationId })"
        >
          {{ artifactPath }}
        </el-tag>
      </div>
      <div
        v-if="card.executionAudit && card.executionAudit.length"
        class="delegation-audit-block"
      >
        <button
          type="button"
          class="delegation-output-toggle"
          data-test="delegation-audit-toggle"
          @click="toggleAudit(card.delegationId)"
        >
          <span>{{ isAuditExpanded(card.delegationId) ? '收起' : '展开' }}执行证据（{{ card.executionAudit.length }}）</span>
          <small>{{ auditSummaryLabel(card.executionAudit) }}</small>
        </button>
        <ul
          v-if="isAuditExpanded(card.delegationId)"
          class="delegation-audit-list"
          data-test="delegation-audit-list"
        >
          <li
            v-for="(entry, idx) in card.executionAudit"
            :key="`${card.delegationId}-audit-${idx}`"
            class="delegation-audit-item"
          >
            <el-tag
              size="small"
              effect="plain"
              :type="auditTagTone(entry.commandClass)"
            >
              {{ entry.commandClass }}
            </el-tag>
            <code class="delegation-audit-tool">{{ entry.toolName }}</code>
            <span class="delegation-audit-summary">{{ entry.summary || entry.status }}</span>
            <small v-if="entry.exitCode != null" class="delegation-audit-meta">exit {{ entry.exitCode }}</small>
            <small v-if="entry.durationMs != null" class="delegation-audit-meta">{{ entry.durationMs }}ms</small>
          </li>
        </ul>
      </div>
      <div v-if="card.actionMessage" class="delegation-action-message">
        {{ card.actionMessage }}
      </div>

      <footer
        v-if="hasAnyAction(card)"
        class="delegation-actions"
        data-test="delegation-actions"
      >
        <el-button
          v-if="actionsFor(card).canStop"
          size="small"
          type="danger"
          plain
          :loading="isBusy(card.delegationId, 'stop')"
          data-test="delegation-stop-btn"
          @click="$emit('stop-delegation', { runId: card.runId, delegationId: card.delegationId })"
        >
          停止
        </el-button>
        <el-button
          v-if="actionsFor(card).canIntegrate"
          size="small"
          type="primary"
          plain
          :loading="isBusy(card.delegationId, 'integrate')"
          data-test="delegation-integrate-btn"
          @click="$emit('integrate-delegation', { runId: card.runId, delegationId: card.delegationId })"
        >
          合入
        </el-button>
        <el-button
          v-if="actionsFor(card).canDiscard"
          size="small"
          type="danger"
          plain
          :loading="isBusy(card.delegationId, 'cleanup')"
          data-test="delegation-discard-btn"
          @click="$emit('cleanup-delegation', { runId: card.runId, delegationId: card.delegationId, discard: true })"
        >
          丢弃工作区
        </el-button>
        <el-button
          v-if="actionsFor(card).canCleanup"
          size="small"
          plain
          :loading="isBusy(card.delegationId, 'cleanup')"
          data-test="delegation-cleanup-btn"
          @click="$emit('cleanup-delegation', { runId: card.runId, delegationId: card.delegationId, discard: false })"
        >
          清理工作区
        </el-button>
      </footer>
    </article>
  </section>
</template>

<script setup lang="ts">
import { reactive } from 'vue';
import {
  delegationCardActions,
  delegationStatusMeta,
  integrationStatusMeta,
  isDelegationActive,
  summarizeWorktreeDiff,
  type DelegationAuditEntry,
  type DelegationCardState,
} from '../../lib/delegation-state.js';

const props = defineProps<{
  delegations: ReadonlyArray<DelegationCardState>;
  busyActions?: Record<string, boolean>;
}>();

defineEmits<{
  (e: 'stop-delegation', payload: { runId: string; delegationId: string }): void;
  (e: 'integrate-delegation', payload: { runId: string; delegationId: string }): void;
  (e: 'cleanup-delegation', payload: { runId: string; delegationId: string; discard: boolean }): void;
  (e: 'inspect-delegation-diff', payload: { runId: string; delegationId: string }): void;
  (e: 'preview-artifact', payload: { runId: string; path: string; delegationId?: string }): void;
}>();

const outputExpanded = reactive<Record<string, boolean>>({});
const diffExpanded = reactive<Record<string, boolean>>({});
const auditExpanded = reactive<Record<string, boolean>>({});

function statusMeta(status?: string) {
  return delegationStatusMeta(status);
}

function integrationMeta(card: DelegationCardState) {
  return integrationStatusMeta(card.integrationStatus, card.cleanupStatus);
}

function diffSummary(card: DelegationCardState) {
  return summarizeWorktreeDiff(card.worktree);
}

function actionsFor(card: DelegationCardState) {
  return delegationCardActions(card);
}

function hasAnyAction(card: DelegationCardState): boolean {
  const actions = actionsFor(card);
  return actions.canStop || actions.canIntegrate || actions.canDiscard || actions.canCleanup;
}

function isBusy(delegationId: string, action: string): boolean {
  return Boolean(props.busyActions?.[`${delegationId}:${action}`]);
}

function workspaceChipLabel(card: DelegationCardState): string {
  if (card.workspaceMode !== 'ISOLATED_WRITE') return '只读';
  const summary = diffSummary(card);
  return summary?.shortBranch ? `隔离写 · ${summary.shortBranch}` : '隔离写';
}

function formatUpstreamRef(delegationId: string): string {
  const match = props.delegations.find((item) => item.delegationId === delegationId);
  return match ? `#${match.sequenceNo}` : delegationId.slice(0, 8);
}

function isOutputExpanded(card: DelegationCardState): boolean {
  if (card.delegationId in outputExpanded) return outputExpanded[card.delegationId];
  return isDelegationActive(card.status);
}

function toggleOutput(card: DelegationCardState): void {
  outputExpanded[card.delegationId] = !isOutputExpanded(card);
}

function isDiffExpanded(delegationId: string): boolean {
  return Boolean(diffExpanded[delegationId]);
}

function toggleDiff(delegationId: string): void {
  diffExpanded[delegationId] = !isDiffExpanded(delegationId);
}

function isAuditExpanded(delegationId: string): boolean {
  return Boolean(auditExpanded[delegationId]);
}

function toggleAudit(delegationId: string): void {
  auditExpanded[delegationId] = !isAuditExpanded(delegationId);
}

function auditTagTone(commandClass?: string): 'success' | 'warning' | 'primary' | 'info' {
  if (commandClass === 'TEST') return 'success';
  if (commandClass === 'LINT') return 'warning';
  if (commandClass === 'BUILD') return 'primary';
  return 'info';
}

function verificationBadge(card: DelegationCardState): { label: string; type: 'success' | 'warning' | 'danger' } | null {
  const gate = card.extensions?.verificationGate;
  if (!gate || typeof gate !== 'object' || Array.isArray(gate)) return null;
  const status = (gate as Record<string, unknown>).status;
  if (status === 'PASSED') return { label: '验证通过', type: 'success' };
  if (status === 'REQUIRED') return { label: '缺少验证', type: 'warning' };
  if (status === 'FAILED') return { label: '验证失败', type: 'danger' };
  return null;
}

function artifactCount(card: DelegationCardState): number {
  return artifactPaths(card).length;
}

function artifactPaths(card: DelegationCardState): string[] {
  const artifacts = card.extensions?.artifacts;
  if (!Array.isArray(artifacts)) return [];
  return artifacts.filter((item): item is string => typeof item === 'string' && item.trim().length > 0);
}

function missingArtifacts(card: DelegationCardState): string[] {
  const check = card.extensions?.artifactCheck;
  if (!check || typeof check !== 'object' || Array.isArray(check)) return [];
  const record = check as Record<string, unknown>;
  if (record.satisfied !== false || !Array.isArray(record.missing)) return [];
  return record.missing.filter((item): item is string => typeof item === 'string');
}

function auditSummaryLabel(entries: ReadonlyArray<DelegationAuditEntry>): string {
  const testCount = entries.filter((e) => e.commandClass === 'TEST').length;
  const lintCount = entries.filter((e) => e.commandClass === 'LINT').length;
  const buildCount = entries.filter((e) => e.commandClass === 'BUILD').length;
  const failedCount = entries.filter((e) => e.status === 'FAILED').length;
  const parts: string[] = [];
  if (testCount > 0) parts.push(`${testCount} 次测试`);
  if (lintCount > 0) parts.push(`${lintCount} 次检查`);
  if (buildCount > 0) parts.push(`${buildCount} 次构建`);
  if (failedCount > 0) parts.push(`${failedCount} 项失败`);
  return parts.length ? parts.join(' · ') : '工具调用记录';
}
</script>

<style scoped>
.delegation-card-list {
  display: grid;
  gap: 10px;
  margin: 12px 0 4px;
}
.delegation-card {
  padding: 12px 14px;
  border: 1px solid var(--aw-border);
  border-radius: var(--aw-radius-md);
  background: var(--aw-bg-surface);
  display: grid;
  gap: 8px;
}
.delegation-card-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}
.delegation-identity {
  display: flex;
  align-items: baseline;
  gap: 8px;
  flex-wrap: wrap;
  min-width: 0;
}
.delegation-identity strong {
  font-size: 13px;
  color: var(--aw-text-primary);
}
.delegation-identity small {
  font-family: var(--aw-font-mono);
  font-size: 11px;
  color: var(--aw-text-tertiary);
}
.delegation-badges {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.delegation-diff-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 12px;
  color: var(--aw-text-secondary);
}
.delegation-diff-metrics {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-family: var(--aw-font-mono);
}
.diff-add { color: var(--el-color-success); }
.diff-del { color: var(--el-color-danger); }
.diff-empty { color: var(--aw-text-tertiary); }
.delegation-diff-detail {
  display: grid;
  gap: 6px;
}
.delegation-diff-repo small {
  display: block;
  margin-bottom: 2px;
  font-family: var(--aw-font-mono);
  font-size: 11px;
  color: var(--aw-text-tertiary);
}
.delegation-diff-detail pre,
.delegation-output {
  margin: 0;
  padding: 8px 10px;
  border-radius: var(--aw-radius-xs);
  background: var(--aw-bg-subtle);
  border: 1px solid var(--aw-border-subtle);
  font-family: var(--aw-font-mono);
  font-size: 12px;
  line-height: 1.55;
  color: var(--aw-text-secondary);
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  max-height: 260px;
  overflow: auto;
}
.delegation-output-section {
  display: grid;
  gap: 6px;
}
.delegation-output-toggle {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 4px 0;
  border: 0;
  background: transparent;
  color: var(--aw-text-secondary);
  font-size: 12px;
  cursor: pointer;
}
.delegation-output-toggle:hover {
  color: var(--aw-text-primary);
}
.delegation-output-toggle small {
  color: var(--aw-text-tertiary);
}
.delegation-alert {
  margin-top: 2px;
}
.delegation-action-message {
  font-size: 12px;
  color: var(--aw-text-secondary);
}
.delegation-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
  flex-wrap: wrap;
}
.delegation-audit-block {
  display: grid;
  gap: 4px;
}
.delegation-audit-list {
  margin: 0;
  padding: 6px 8px;
  list-style: none;
  border-radius: var(--aw-radius-xs);
  background: var(--aw-bg-subtle);
  border: 1px solid var(--aw-border-subtle);
  display: grid;
  gap: 4px;
}
.delegation-audit-item {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  font-size: 11.5px;
}
.delegation-audit-tool {
  font-family: var(--aw-font-mono);
  color: var(--aw-text-secondary);
}
.delegation-audit-summary {
  color: var(--aw-text-primary);
  overflow-wrap: anywhere;
  flex: 1;
  min-width: 140px;
}
.delegation-audit-meta {
  font-family: var(--aw-font-mono);
  color: var(--aw-text-tertiary);
}
.delegation-diff-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
.delegation-artifact-row {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.delegation-artifact-label {
  font-size: 11.5px;
  color: var(--aw-text-tertiary);
}
.delegation-artifact-chip {
  cursor: pointer;
  font-family: var(--aw-font-mono);
}
</style>
