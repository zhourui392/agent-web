<template>
  <admin-shell active="orchestration-metrics" @ready="onReady">
    <template #header-actions>
      <el-button text :loading="loading" data-test="metrics-refresh-btn" @click="loadOverview">
        刷新
      </el-button>
    </template>

    <div v-loading="loading" class="orch-metrics" data-test="orchestration-metrics-page">
      <el-card shadow="never" class="filters" data-test="orchestration-metrics-filter">
        <el-form inline>
          <el-form-item label="时间范围">
            <el-select
              v-model="filter.days"
              data-test="metrics-days-select"
              style="width: 130px"
              @change="loadOverview"
            >
              <el-option label="最近 7 天" value="7" />
              <el-option label="最近 30 天" value="30" />
              <el-option label="最近 90 天" value="90" />
              <el-option label="全部" value="all" />
            </el-select>
          </el-form-item>
          <el-form-item label="运行时">
            <el-select
              v-model="filter.agentType"
              data-test="metrics-runtime-select"
              clearable
              placeholder="全部"
              style="width: 140px"
              @change="loadOverview"
            >
              <el-option label="Codex" value="CODEX" />
              <el-option label="Antigravity" value="ANTIGRAVITY" />
            </el-select>
          </el-form-item>
          <el-form-item label="工作区模式">
            <el-select
              v-model="filter.workspaceMode"
              data-test="metrics-workspace-select"
              clearable
              placeholder="全部"
              style="width: 150px"
              @change="loadOverview"
            >
              <el-option label="只读" value="READ_ONLY" />
              <el-option label="隔离写" value="ISOLATED_WRITE" />
            </el-select>
          </el-form-item>
          <el-button type="primary" data-test="metrics-apply-btn" @click="loadOverview">应用</el-button>
          <el-button data-test="metrics-reset-btn" @click="resetFilter">重置</el-button>
        </el-form>
      </el-card>

      <el-alert
        v-if="loadError"
        :title="loadError"
        type="error"
        show-icon
        :closable="false"
      />

      <template v-if="overview">
        <div class="metric-grid" data-test="orchestration-kpi-grid">
          <el-card v-for="card in kpiCards" :key="card.label" shadow="never">
            <div class="metric-label">{{ card.label }}</div>
            <div class="metric-value">{{ card.value }}</div>
            <div class="metric-note">{{ card.note }}</div>
          </el-card>
        </div>

        <el-card shadow="never" data-test="runtime-comparison-card">
          <template #header>
            <div class="card-header-row">
              <b>运行时对比（Codex vs Antigravity）</b>
              <el-tag size="small" :type="deltaSummary.hasBoth ? 'success' : 'info'">
                {{ deltaSummary.hasBoth ? '可对比' : '样本不足' }}
              </el-tag>
            </div>
          </template>
          <el-alert
            :title="deltaSummary.summaryText"
            :type="deltaSummary.hasBoth ? 'success' : 'info'"
            show-icon
            :closable="false"
            class="delta-alert"
            data-test="runtime-delta-banner"
          />
          <el-empty
            v-if="overview.runtimeComparison.length === 0"
            description="暂无委派记录"
            :image-size="64"
          />
          <el-table
            v-else
            :data="overview.runtimeComparison"
            border
            size="small"
            data-test="runtime-comparison-table"
          >
            <el-table-column label="运行时" width="130">
              <template #default="{ row }">
                <el-tag size="small" :type="runtimeTagType(row.agentType)">
                  {{ runtimeLabel(row.agentType) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="totalCount" label="委派总数" align="right" width="90" />
            <el-table-column label="成功 / 终态" align="right" width="110">
              <template #default="{ row }">{{ row.succeededCount }} / {{ row.terminalCount }}</template>
            </el-table-column>
            <el-table-column label="成功率" align="right" width="90">
              <template #default="{ row }">
                {{ formatPercent(row.successRate, row.terminalCount) }}
              </template>
            </el-table-column>
            <el-table-column label="平均耗时" align="right" width="100">
              <template #default="{ row }">{{ formatLatencyMs(row.avgDurationMs) }}</template>
            </el-table-column>
            <el-table-column label="P50 / P95" align="right" width="140">
              <template #default="{ row }">
                {{ formatLatencyMs(row.p50DurationMs) }} / {{ formatLatencyMs(row.p95DurationMs) }}
              </template>
            </el-table-column>
            <el-table-column label="验证门禁通过率" align="right" width="140">
              <template #default="{ row }">
                {{ formatPercent(row.verificationPassRate, row.verificationCheckedCount) }}
                <span class="sub-count">
                  ({{ row.verificationPassedCount }}/{{ row.verificationCheckedCount }})
                </span>
              </template>
            </el-table-column>
            <el-table-column prop="retryCount" label="重试" align="right" width="70" />
            <el-table-column prop="scopeViolationCount" label="越界" align="right" width="70" />
            <el-table-column prop="mergeConflictCount" label="合并冲突" align="right" width="90" />
          </el-table>
        </el-card>

        <div class="two-columns">
          <el-card shadow="never" data-test="daily-trend-card">
            <template #header>
              <div class="card-header-row">
                <b>每日委派趋势（双运行时）</b>
                <div class="legend">
                  <span class="legend-item"><i class="dot dot-codex"></i>Codex</span>
                  <span class="legend-item"><i class="dot dot-anti"></i>Antigravity</span>
                </div>
              </div>
            </template>
            <el-empty
              v-if="overview.dailyTrend.length === 0"
              description="暂无趋势数据"
              :image-size="64"
            />
            <div v-else class="bars" data-test="daily-trend-bars">
              <div
                v-for="item in overview.dailyTrend"
                :key="item.date"
                class="bar-col"
                :title="`${item.date}：总 ${item.totalCount}（Codex ${item.codexCount} / Antigravity ${item.antigravityCount}，失败 ${item.failedCount}）`"
              >
                <div class="bar-pair">
                  <div class="bar bar-codex" :style="{ height: barHeight(item.codexCount) }"></div>
                  <div class="bar bar-anti" :style="{ height: barHeight(item.antigravityCount) }"></div>
                </div>
                <small>{{ item.date.slice(5) }}</small>
              </div>
            </div>
          </el-card>

          <div class="side-stack">
            <el-card shadow="never" data-test="failure-code-card">
              <template #header><b>失败码分布</b></template>
              <div v-if="failureCodeEntries.length === 0" class="muted-empty">暂无失败记录</div>
              <div v-else class="tag-grid">
                <el-tag
                  v-for="[code, count] in failureCodeEntries"
                  :key="code"
                  type="danger"
                  effect="plain"
                  size="small"
                >
                  {{ code }} · {{ count }}
                </el-tag>
              </div>
            </el-card>
            <el-card shadow="never" data-test="plan-approval-card">
              <template #header><b>计划审批状态</b></template>
              <div v-if="approvalEntries.length === 0" class="muted-empty">暂无编排计划</div>
              <div v-else class="tag-grid">
                <el-tag
                  v-for="[status, count] in approvalEntries"
                  :key="status"
                  type="info"
                  effect="plain"
                  size="small"
                >
                  {{ approvalStatusLabel(status) }} · {{ count }}
                </el-tag>
              </div>
            </el-card>
          </div>
        </div>

        <el-card shadow="never" data-test="role-breakdown-card">
          <template #header><b>角色执行表现</b></template>
          <el-table
            :data="overview.roleBreakdown"
            border
            size="small"
            empty-text="暂无角色执行记录"
          >
            <el-table-column label="角色" min-width="180">
              <template #default="{ row }">
                <b>{{ row.displayName }}</b>
                <span class="sub-count"> @{{ row.roleMention }}</span>
              </template>
            </el-table-column>
            <el-table-column label="运行时" width="120">
              <template #default="{ row }">
                <el-tag size="small" :type="runtimeTagType(row.agentType)">
                  {{ runtimeLabel(row.agentType) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="totalCount" label="委派数" align="right" width="90" />
            <el-table-column prop="succeededCount" label="成功" align="right" width="80" />
            <el-table-column prop="failedCount" label="失败" align="right" width="80" />
            <el-table-column label="成功率" align="right" width="90">
              <template #default="{ row }">
                {{ formatPercent(row.successRate, row.succeededCount + row.failedCount) }}
              </template>
            </el-table-column>
            <el-table-column label="平均耗时" align="right" width="100">
              <template #default="{ row }">{{ formatLatencyMs(row.avgDurationMs) }}</template>
            </el-table-column>
            <el-table-column label="门禁通过" align="right" width="100">
              <template #default="{ row }">
                {{ row.verificationPassedCount }} / {{ row.verificationCheckedCount }}
              </template>
            </el-table-column>
            <el-table-column prop="scopeViolationCount" label="越界" align="right" width="70" />
          </el-table>
        </el-card>

        <el-card shadow="never" data-test="recent-failures-card">
          <template #header><b>最近失败 / 中断委派</b></template>
          <el-table
            :data="overview.recentFailures"
            border
            size="small"
            empty-text="暂无失败或中断委派"
          >
            <el-table-column label="时间" width="165">
              <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
            </el-table-column>
            <el-table-column label="角色" width="130">
              <template #default="{ row }">@{{ row.roleMention }}</template>
            </el-table-column>
            <el-table-column label="运行时" width="110">
              <template #default="{ row }">
                <el-tag size="small" :type="runtimeTagType(row.agentType)">
                  {{ runtimeLabel(row.agentType) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="状态 / 失败码" width="180">
              <template #default="{ row }">
                <el-tag size="small" type="danger">{{ row.failureCode || row.status }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="耗时" align="right" width="90">
              <template #default="{ row }">{{ formatLatencyMs(row.durationMs) }}</template>
            </el-table-column>
            <el-table-column prop="publicError" label="错误摘要" min-width="220" show-overflow-tooltip />
            <el-table-column label="操作" width="96">
              <template #default="{ row }">
                <el-button
                  v-if="row.sessionId"
                  text
                  type="primary"
                  size="small"
                  @click="openConversation(row.sessionId)"
                >
                  查看对话
                </el-button>
                <span v-else class="sub-count">—</span>
              </template>
            </el-table-column>
          </el-table>
        </el-card>
      </template>
    </div>
  </admin-shell>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue';
import { ElMessage } from 'element-plus';
import { fetchOrchestrationMetricsOverview } from '../api/orchestration-metrics.js';
import {
  approvalStatusLabel,
  computeRuntimeDelta,
  formatLatencyMs,
  formatPercent,
  runtimeLabel,
  type OrchestrationMetricsFilter,
  type OrchestrationMetricsOverview,
} from '../../lib/orchestration-metrics.js';

const loading = ref(false);
const loadError = ref('');
const overview = ref<OrchestrationMetricsOverview | null>(null);
const filter = ref<OrchestrationMetricsFilter>({
  days: '30',
  workspaceMode: '',
  agentType: '',
});

const deltaSummary = computed(() =>
  computeRuntimeDelta(overview.value ? overview.value.runtimeComparison : []),
);

const kpiCards = computed(() => {
  const data = overview.value;
  if (!data) {
    return [];
  }
  return [
    {
      label: '委派总数',
      value: String(data.totalDelegations),
      note: `活跃 ${data.activeDelegations} / 终态 ${data.terminalDelegations}`,
    },
    {
      label: '成功率',
      value: formatPercent(data.successRate, data.terminalDelegations),
      note: `成功 ${data.succeededCount} / 失败 ${data.failedCount}`,
    },
    {
      label: '平均耗时',
      value: formatLatencyMs(data.avgDurationMs),
      note: `P50 ${formatLatencyMs(data.p50DurationMs)} · P95 ${formatLatencyMs(data.p95DurationMs)}`,
    },
    {
      label: '验证门禁通过率',
      value: formatPercent(data.verificationPassRate, data.verificationCheckedCount),
      note: `通过 ${data.verificationPassedCount} / 校验 ${data.verificationCheckedCount}`,
    },
    {
      label: '重试次数',
      value: String(data.retryTotalCount),
      note: `自动 ${data.autoRetryCount} / 手动 ${data.manualRetryCount}`,
    },
    {
      label: '越界与合并冲突',
      value: `${data.scopeViolationCount} / ${data.mergeConflictCount}`,
      note: `自动派发 ${data.autoDispatchedCount} 次`,
    },
  ];
});

const failureCodeEntries = computed(() =>
  overview.value ? Object.entries(overview.value.failureByCode) : [],
);

const approvalEntries = computed(() =>
  overview.value ? Object.entries(overview.value.planApprovalBreakdown) : [],
);

const maxDailyCount = computed(() => {
  const items = overview.value?.dailyTrend || [];
  let max = 1;
  for (const item of items) {
    if (item.codexCount > max) max = item.codexCount;
    if (item.antigravityCount > max) max = item.antigravityCount;
  }
  return max;
});

function barHeight(count: number): string {
  if (count <= 0) {
    return '2px';
  }
  return `${Math.max(6, Math.round((count / maxDailyCount.value) * 160))}px`;
}

function runtimeTagType(agentType: string): 'primary' | 'success' | 'info' {
  const upper = (agentType || '').toUpperCase();
  if (upper === 'CODEX') return 'primary';
  if (upper === 'ANTIGRAVITY') return 'success';
  return 'info';
}

function formatTime(epochMs: number): string {
  return epochMs ? new Date(epochMs).toLocaleString('zh-CN') : '—';
}

function openConversation(sessionId: string): void {
  location.href = `/admin/conversations.html?sessionId=${encodeURIComponent(sessionId)}`;
}

async function loadOverview(): Promise<void> {
  loading.value = true;
  loadError.value = '';
  try {
    overview.value = await fetchOrchestrationMetricsOverview(filter.value);
  } catch (err) {
    const message = err instanceof Error ? err.message : String(err);
    loadError.value = `加载编排观测指标失败：${message}`;
    ElMessage.error(loadError.value);
  } finally {
    loading.value = false;
  }
}

function resetFilter(): void {
  filter.value = { days: '30', workspaceMode: '', agentType: '' };
  loadOverview();
}

function onReady(): void {
  loadOverview();
}
</script>

<style scoped>
.orch-metrics {
  display: grid;
  gap: 16px;
}
.filters :deep(.el-form-item) {
  margin-bottom: 0;
}
.metric-grid {
  display: grid;
  grid-template-columns: repeat(6, minmax(140px, 1fr));
  gap: 12px;
}
.metric-label,
.metric-note {
  color: var(--aw-text-tertiary);
  font-size: 12px;
}
.metric-value {
  font-size: 24px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  color: var(--aw-text-primary);
  margin: 8px 0;
}
.card-header-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.delta-alert {
  margin-bottom: 12px;
}
.sub-count {
  color: var(--aw-text-muted);
  font-size: 12px;
}
.two-columns {
  display: grid;
  grid-template-columns: 2fr 1fr;
  gap: 16px;
}
.side-stack {
  display: grid;
  gap: 16px;
  align-content: start;
}
.legend {
  display: flex;
  gap: 12px;
  font-size: 12px;
  color: var(--aw-text-secondary);
}
.legend-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}
.dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  display: inline-block;
}
.dot-codex {
  background: var(--el-color-primary);
}
.dot-anti {
  background: var(--el-color-success);
}
.bars {
  height: 200px;
  display: flex;
  align-items: flex-end;
  gap: 10px;
  overflow-x: auto;
  padding-top: 8px;
}
.bar-col {
  min-width: 28px;
  text-align: center;
  color: var(--aw-text-muted);
}
.bar-pair {
  display: flex;
  align-items: flex-end;
  justify-content: center;
  gap: 3px;
  height: 164px;
}
.bar {
  width: 9px;
  border-radius: 3px 3px 0 0;
}
.bar-codex {
  background: var(--el-color-primary);
}
.bar-anti {
  background: var(--el-color-success);
}
.bar-col small {
  display: block;
  font-size: 10px;
  margin-top: 4px;
}
.tag-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.muted-empty {
  color: var(--aw-text-muted);
  font-size: 13px;
}
@media (max-width: 1200px) {
  .metric-grid {
    grid-template-columns: repeat(3, 1fr);
  }
  .two-columns {
    grid-template-columns: 1fr;
  }
}
</style>
