<!--
  DelegationInspectDrawer — 逐文件 Diff 查看与产物内容安全预览抽屉

  复用已注册 Element Plus 组件（零 v-html），支持多仓切换、单文件过滤、
  带行号的红绿 Diff 渲染以及受限大小产物文本预览。

  @author zhourui
  @since 2026-12-20
-->
<template>
  <el-drawer
    :model-value="modelValue"
    :title="title"
    :size="isMobile ? '100%' : '58%'"
    direction="rtl"
    append-to-body
    data-test="delegation-inspect-drawer"
    @update:model-value="value => emit('update:modelValue', Boolean(value))"
  >
    <div v-loading="loading" class="inspect-drawer-body">
      <el-alert
        v-if="error"
        type="error"
        show-icon
        :closable="false"
        :title="error"
      />

      <template v-else-if="mode === 'diff'">
        <div v-if="repos.length > 1" class="inspect-toolbar">
          <span class="inspect-label">仓库</span>
          <el-select
            :model-value="selectedRepo"
            size="small"
            style="width: 240px"
            data-test="diff-repo-select"
            @update:model-value="value => emit('select-repo', String(value))"
          >
            <el-option v-for="repo in repos" :key="repo" :label="repo" :value="repo" />
          </el-select>
        </div>

        <div v-if="diff && diff.changedFiles.length" class="inspect-file-chips">
          <el-tag
            size="small"
            :effect="!selectedFile ? 'dark' : 'plain'"
            class="inspect-file-chip"
            data-test="diff-file-chip"
            @click="emit('select-file', '')"
          >
            全部文件 ({{ diff.changedFiles.length }})
          </el-tag>
          <el-tag
            v-for="file in diff.changedFiles"
            :key="file"
            size="small"
            :effect="selectedFile === file ? 'dark' : 'plain'"
            class="inspect-file-chip"
            data-test="diff-file-chip"
            @click="emit('select-file', file)"
          >
            {{ file }}
          </el-tag>
        </div>

        <el-alert
          v-if="diff?.truncated"
          type="warning"
          show-icon
          :closable="false"
          title="Diff 内容超过上限已截断，可点击上方单个文件芯片查看完整改动。"
        />

        <div
          v-if="parsedFiles.length"
          class="diff-viewer"
          data-test="delegation-diff-viewer"
        >
          <article v-for="file in parsedFiles" :key="file.path" class="diff-file-card">
            <header class="diff-file-header">
              <code class="diff-file-path">{{ file.path }}</code>
              <div class="diff-file-counts">
                <span class="diff-count-add">+{{ file.additions }}</span>
                <span class="diff-count-del">-{{ file.deletions }}</span>
              </div>
            </header>
            <div class="diff-lines">
              <div
                v-for="(line, idx) in file.lines"
                :key="`${file.path}-${idx}`"
                class="diff-line"
                :class="`is-${line.kind}`"
              >
                <span class="diff-gutter">{{ line.oldLine ?? '' }}</span>
                <span class="diff-gutter">{{ line.newLine ?? '' }}</span>
                <code class="diff-code">{{ line.text }}</code>
              </div>
            </div>
          </article>
        </div>

        <el-empty v-else-if="!loading" description="当前 worktree 无可展示的 Diff 内容" />
      </template>

      <template v-else-if="mode === 'artifact'">
        <template v-if="artifact">
          <div class="inspect-artifact-meta">
            <code class="artifact-path-code">{{ artifact.path }}</code>
            <el-tag size="small" effect="plain" type="info">
              {{ artifact.source === 'WORKTREE' ? '隔离工作区' : '主工作区' }}
            </el-tag>
            <el-tag size="small" effect="plain" type="info">
              {{ formatByteSize(artifact.sizeBytes) }}
            </el-tag>
            <el-button
              v-if="!artifact.binary"
              size="small"
              plain
              @click="copyArtifactContent"
            >
              复制内容
            </el-button>
          </div>
          <el-alert
            v-if="artifact.binary"
            type="warning"
            show-icon
            :closable="false"
            title="检测到二进制文件内容，暂不支持文本预览。"
          />
          <el-alert
            v-if="artifact.truncated"
            type="warning"
            show-icon
            :closable="false"
            title="文件超过预览上限（128 KiB），以下仅展示前部内容。"
          />
          <pre
            v-if="!artifact.binary"
            class="artifact-preview-code"
            data-test="artifact-preview-content"
          >{{ artifact.content }}</pre>
        </template>
        <el-empty v-else-if="!loading" description="未找到可预览的产物内容" />
      </template>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed } from 'vue';
import { ElMessage } from 'element-plus';
import { copySegment } from '../../lib/clipboard.js';
import {
  formatByteSize,
  parseUnifiedDiff,
  type ArtifactPreviewView,
  type DelegationDiffView,
} from '../../lib/delegation-diff.js';

const props = defineProps<{
  modelValue: boolean;
  mode: 'diff' | 'artifact';
  title: string;
  loading: boolean;
  error: string;
  diff: DelegationDiffView | null;
  repos: ReadonlyArray<string>;
  selectedRepo: string;
  selectedFile: string;
  artifact: ArtifactPreviewView | null;
  isMobile?: boolean;
}>();

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void;
  (e: 'select-repo', repoRelPath: string): void;
  (e: 'select-file', filePath: string): void;
}>();

const parsedFiles = computed(() => parseUnifiedDiff(props.diff?.diffText));

async function copyArtifactContent(): Promise<void> {
  if (!props.artifact?.content) return;
  try {
    await copySegment(props.artifact.content);
    ElMessage.success('已复制产物内容');
  } catch {
    ElMessage.error('复制失败');
  }
}
</script>

<style scoped>
.inspect-drawer-body {
  display: grid;
  gap: 12px;
  min-height: 160px;
}
.inspect-toolbar,
.inspect-artifact-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.inspect-label {
  font-size: 12px;
  color: var(--aw-text-secondary);
}
.inspect-file-chips {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}
.inspect-file-chip {
  cursor: pointer;
  font-family: var(--aw-font-mono);
}
.diff-viewer {
  display: grid;
  gap: 10px;
}
.diff-file-card {
  border: 1px solid var(--aw-border);
  border-radius: var(--aw-radius-sm);
  overflow: hidden;
  background: var(--aw-bg-surface);
}
.diff-file-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 6px 10px;
  background: var(--aw-bg-subtle);
  border-bottom: 1px solid var(--aw-border-subtle);
}
.diff-file-path,
.artifact-path-code {
  font-family: var(--aw-font-mono);
  font-size: 12px;
  color: var(--aw-text-primary);
  overflow-wrap: anywhere;
}
.diff-file-counts {
  display: flex;
  gap: 8px;
  font-family: var(--aw-font-mono);
  font-size: 11.5px;
}
.diff-count-add {
  color: var(--el-color-success);
}
.diff-count-del {
  color: var(--el-color-danger);
}
.diff-lines {
  overflow-x: auto;
  font-family: var(--aw-font-mono);
  font-size: 11.5px;
  line-height: 1.5;
}
.diff-line {
  display: grid;
  grid-template-columns: 44px 44px minmax(0, 1fr);
  white-space: pre;
}
.diff-line.is-add {
  background: rgba(34, 197, 94, 0.14);
}
.diff-line.is-del {
  background: rgba(239, 68, 68, 0.14);
}
.diff-line.is-hunk {
  background: rgba(59, 130, 246, 0.1);
  color: var(--el-color-primary);
}
.diff-line.is-meta {
  color: var(--aw-text-tertiary);
  background: var(--aw-bg-subtle);
}
.diff-gutter {
  padding: 0 6px;
  text-align: right;
  color: var(--aw-text-tertiary);
  user-select: none;
  border-right: 1px solid var(--aw-border-subtle);
}
.diff-code {
  padding: 0 10px;
}
.artifact-preview-code {
  margin: 0;
  padding: 12px;
  border-radius: var(--aw-radius-sm);
  border: 1px solid var(--aw-border-subtle);
  background: var(--aw-bg-subtle);
  font-family: var(--aw-font-mono);
  font-size: 12px;
  line-height: 1.55;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  max-height: 70vh;
  overflow: auto;
}
</style>
