<template>
  <admin-shell active="dashboard" @ready="onReady">
    <template #header-actions>
      <el-button text :loading="loading" @click="loadAll">
        <el-icon><refresh /></el-icon>
        <span>刷新</span>
      </el-button>
    </template>

    <div v-loading="loading" class="view-wrap">
      <div class="dashboard-heading">
        <h1>运行大盘</h1>
        <p>实时汇总平台会话总量、自评准确率、近 {{ trend.length || trendDays }} 天活跃趋势及分布。</p>
      </div>

      <el-row :gutter="16">
        <el-col v-for="kpi in kpis" :key="kpi.label" :xs="24" :sm="12">
          <el-card class="kpi-card" shadow="never">
            <div class="kpi-top">
              <div class="kpi-label">{{ kpi.label }}</div>
              <span class="kpi-icon" aria-hidden="true">
                <el-icon><component :is="kpi.icon" /></el-icon>
              </span>
            </div>
            <div class="kpi-value">{{ kpi.value }}</div>
          </el-card>
        </el-col>
      </el-row>

      <el-card class="mt16" shadow="never">
        <div class="chart-card-header">
          <div class="section-title" style="margin: 0;">近 {{ trend.length }} 天趋势</div>
          <div class="trend-legend" style="margin: 0;">
            <span class="dot"></span>
            <span>会话量</span>
          </div>
        </div>
        <svg
          v-if="trendChart"
          :viewBox="'0 0 ' + chartW + ' ' + chartH"
          width="100%"
          :height="chartH"
          class="trend-svg"
        >
          <defs>
            <linearGradient id="awTrendArea" x1="0" y1="0" x2="0" y2="1">
              <stop offset="0%" style="stop-color: var(--aw-accent); stop-opacity: 0.22;" />
              <stop offset="100%" style="stop-color: var(--aw-accent); stop-opacity: 0.01;" />
            </linearGradient>
          </defs>
          <line
            v-for="g in trendChart.gridLines"
            :key="'g-' + g.label"
            :x1="padL"
            :y1="g.y"
            :x2="chartW - padR"
            :y2="g.y"
            stroke="var(--aw-border-subtle)"
            stroke-dasharray="3 4"
          />
          <text
            v-for="g in trendChart.gridLines"
            :key="'gl-' + g.label"
            :x="padL - 8"
            :y="g.y + 4"
            font-size="10.5"
            fill="var(--aw-text-muted)"
            text-anchor="end"
          >{{ g.label }}</text>
          <polygon :points="trendChart.areaPts" fill="url(#awTrendArea)" />
          <polyline
            :points="trendChart.chatPts"
            fill="none"
            stroke="var(--aw-accent)"
            stroke-width="2.2"
            stroke-linejoin="round"
            stroke-linecap="round"
          />
          <circle
            v-for="pt in trendChart.points"
            :key="pt.date"
            :cx="pt.x"
            :cy="pt.y"
            r="3"
            fill="var(--aw-bg-surface)"
            stroke="var(--aw-accent)"
            stroke-width="1.8"
          >
            <title>{{ pt.date }}：{{ pt.value }} 个会话</title>
          </circle>
          <text :x="padL" :y="chartH - 4" font-size="10.5" fill="var(--aw-text-muted)">{{ trendChart.firstDate }}</text>
          <text :x="chartW - padR" :y="chartH - 4" font-size="10.5" fill="var(--aw-text-muted)" text-anchor="end">{{ trendChart.lastDate }}</text>
        </svg>
        <div v-else class="muted" style="padding: 28px 0; text-align: center;">暂无数据</div>
      </el-card>

      <el-row :gutter="16" class="mt16">
        <el-col v-for="dist in distributions" :key="dist.title" :xs="24" :md="12">
          <el-card shadow="never" class="dist-card">
            <div class="section-title">{{ dist.title }}</div>
            <div v-if="dist.rows.length" class="dist-list">
              <div v-for="row in dist.rows" :key="row.key" class="dist-row">
                <div class="dist-row-head">
                  <span class="dist-key">{{ row.key }}</span>
                  <span class="dist-count">{{ row.count }} <small>({{ row.pctLabel }})</small></span>
                </div>
                <div class="dist-bar-track">
                  <div class="dist-bar-fill" :style="{ width: row.pct + '%' }"></div>
                </div>
              </div>
            </div>
            <div v-else class="muted" style="padding: 20px 0; text-align: center; font-size: 13px;">无数据</div>
          </el-card>
        </el-col>
      </el-row>
    </div>
  </admin-shell>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue';
import { ElMessage } from 'element-plus';

interface OverviewChat {
  total: number;
  accuracyRate: number | null;
  byAgentType: Record<string, number>;
  feedback: Record<string, number>;
}

interface Overview {
  chat: OverviewChat;
}

interface TrendPoint {
  date: string;
  chatCount: number;
}

interface DistRow {
  key: string;
  count: number;
  pct: number;
  pctLabel: string;
}

interface Distribution {
  title: string;
  rows: DistRow[];
}

interface Kpi {
  label: string;
  value: string | number;
  icon: string;
}

interface TrendChartPoint {
  date: string;
  value: number;
  x: number;
  y: number;
}

interface TrendChart {
  chatPts: string;
  areaPts: string;
  points: TrendChartPoint[];
  gridLines: { label: number; y: number }[];
  maxV: number;
  firstDate: string;
  lastDate: string;
}

const loading = ref(false);
const overview = ref<Overview | null>(null);
const trend = ref<TrendPoint[]>([]);
const trendDays = 30;
const chartW = 760;
const chartH = 220;
const padL = 42;
const padR = 14;
const padB = 26;
const padT = 16;

async function loadAll(): Promise<void> {
  loading.value = true;
  try {
    const [o, t] = await Promise.all([
      fetch('/api/metrics/overview').then((r) => r.json()) as Promise<Overview>,
      fetch('/api/metrics/trend?days=' + trendDays).then((r) => r.json()) as Promise<TrendPoint[]>,
    ]);
    overview.value = o;
    trend.value = Array.isArray(t) ? t : [];
  } catch (e) {
    ElMessage.error('加载指标失败: ' + e);
  } finally {
    loading.value = false;
  }
}

const onReady = loadAll;

const pct = (v: number | null): string => (v == null ? '—' : (v * 100).toFixed(1) + '%');
const mapRows = (m: Record<string, number> | undefined | null): DistRow[] => {
  if (!m) return [];
  const entries = Object.entries(m);
  const total = entries.reduce((sum, [, v]) => sum + v, 0);
  return entries.map(([k, v]) => {
    const ratio = total > 0 ? (v / total) * 100 : 0;
    return { key: k, count: v, pct: ratio, pctLabel: ratio.toFixed(1) + '%' };
  });
};

const kpis = computed<Kpi[]>(() => {
  const o = overview.value;
  if (!o) {
    return [];
  }
  return [
    { label: '会话总量', value: o.chat.total, icon: 'chat-dot-round' },
    { label: 'AI 准确率(自评)', value: pct(o.chat.accuracyRate), icon: 'circle-check' },
  ];
});

const distributions = computed<Distribution[]>(() => {
  const o = overview.value;
  if (!o) {
    return [];
  }
  return [
    { title: '会话 · Agent 分布', rows: mapRows(o.chat.byAgentType) },
    { title: '会话 · 反馈分布', rows: mapRows(o.chat.feedback) },
  ];
});

const trendChart = computed<TrendChart | null>(() => {
  const data = trend.value;
  if (!data || !data.length) {
    return null;
  }
  const n = data.length;
  const maxV = Math.max(1, ...data.map((p) => p.chatCount));
  const innerW = chartW - padL - padR;
  const innerH = chartH - padT - padB;
  const x = (i: number): number => padL + (n === 1 ? innerW / 2 : (i * innerW) / (n - 1));
  const y = (v: number): number => padT + innerH * (1 - v / maxV);
  const points = data.map((p, i) => ({
    date: p.date,
    value: p.chatCount,
    x: x(i),
    y: y(p.chatCount),
  }));
  const chatPts = points.map((p) => `${p.x},${p.y}`).join(' ');
  const baseY = chartH - padB;
  const firstX = points[0].x;
  const lastX = points[points.length - 1].x;
  const areaPts = `${firstX},${baseY} ${chatPts} ${lastX},${baseY}`;
  const midVal = Math.round(maxV / 2);
  const gridLines = [
    { label: maxV, y: y(maxV) },
    { label: midVal, y: y(midVal) },
    { label: 0, y: y(0) },
  ];
  return {
    chatPts,
    areaPts,
    points,
    gridLines,
    maxV,
    firstDate: data[0].date,
    lastDate: data[n - 1].date,
  };
});
</script>

<style scoped>
.dashboard-heading {
  margin-bottom: 18px;
}
.dashboard-heading h1 {
  margin: 0 0 4px;
  font-size: 20px;
  font-weight: 700;
  letter-spacing: -0.02em;
  color: var(--aw-text-primary);
}
.dashboard-heading p {
  margin: 0;
  font-size: 13px;
  color: var(--aw-text-tertiary);
}
.chart-card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}
.trend-svg {
  display: block;
}
.dist-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.dist-row-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 13px;
  margin-bottom: 5px;
}
.dist-key {
  font-weight: 500;
  color: var(--aw-text-primary);
}
.dist-count {
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  color: var(--aw-text-primary);
}
.dist-count small {
  font-weight: 400;
  color: var(--aw-text-tertiary);
}
.dist-bar-track {
  height: 7px;
  border-radius: 999px;
  background: var(--aw-bg-subtle);
  overflow: hidden;
}
.dist-bar-fill {
  height: 100%;
  border-radius: 999px;
  background: var(--aw-accent);
  transition: width 0.25s var(--aw-ease);
}
</style>
