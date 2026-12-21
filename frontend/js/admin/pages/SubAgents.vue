<template>
  <admin-shell active="sub-agents" @ready="load">
    <div class="view-wrap sub-agent-view">
      <div class="page-heading">
        <div>
          <h2>可配置子 Agent</h2>
          <p>复用本机已安装的 Codex / Antigravity CLI，维护角色运行时、模型覆盖、能力、hooks 和全局提示词；发布后按用户授权使用。</p>
        </div>
        <div class="heading-actions">
          <el-button :loading="loading" @click="load">刷新</el-button>
          <el-button type="primary" @click="startCreate">新建子 Agent</el-button>
        </div>
      </div>

      <div class="editor-layout">
        <el-card shadow="never" class="list-card">
          <div class="list-title">定义列表</div>
          <button
            v-for="record in records"
            :key="record.id"
            type="button"
            class="definition-row"
            :class="{ selected: selectedId === record.id }"
            @click="selectRecord(record)"
          >
            <span>
              <strong>@{{ record.mentionName }}</strong>
              <small>{{ record.displayName }}</small>
            </span>
            <el-tag size="small" effect="plain">
              {{ runtimeTagLabel(record.agentType) }}
            </el-tag>
            <el-tag size="small" :type="workspaceTagType(record.workspaceAccess)">
              {{ workspaceTagLabel(record.workspaceAccess) }}
            </el-tag>
            <el-tag size="small" :type="record.enabled ? 'success' : 'info'">
              {{ record.enabled ? '启用' : '停用' }}
            </el-tag>
            <el-tag v-if="record.publishedRevision" size="small" type="warning">
              v{{ record.publishedRevision }}
            </el-tag>
            <el-tag v-else size="small">仅草稿</el-tag>
          </button>
          <el-empty v-if="!records.length" description="尚未配置子 Agent" />
        </el-card>

        <el-card v-loading="loading" shadow="never" class="editor-card">
          <template #header>
            <div class="card-header">
              <strong>{{ createMode ? '新建定义' : form.displayName || '编辑定义' }}</strong>
              <span v-if="selectedRecord" class="muted">
                版本 {{ selectedRecord.version }} · Published
                {{ selectedRecord.publishedRevision ? `v${selectedRecord.publishedRevision}` : '未发布' }}
              </span>
            </div>
          </template>

          <el-form label-position="top">
            <el-form-item label="Agent 运行时" required>
              <el-select
                v-model="form.agentType"
                data-test="sub-agent-agent-type"
                style="width: 100%"
              >
                <el-option
                  v-for="item in runtimeOptions"
                  :key="item.value"
                  :label="item.label"
                  :value="item.value"
                />
              </el-select>
            </el-form-item>
            <div class="grid two">
              <el-form-item label="Mention 名称" required>
                <el-input v-model="form.mentionName" maxlength="64" placeholder="例如 codex-reviewer" />
              </el-form-item>
              <el-form-item label="显示名称" required>
                <el-input v-model="form.displayName" maxlength="120" />
              </el-form-item>
            </div>
            <el-form-item label="说明">
              <el-input v-model="form.description" type="textarea" :rows="2" maxlength="2000" />
            </el-form-item>
            <div :class="['grid', isCodex ? 'three' : 'two']">
              <el-form-item label="模型">
                <el-input
                  v-model="form.model"
                  clearable
                  maxlength="256"
                  :placeholder="`留空使用本机 ${runtimeDisplayName} 默认模型`"
                  data-test="sub-agent-model"
                />
              </el-form-item>
              <el-form-item label="思考等级">
                <el-select
                  v-model="form.reasoningEffort"
                  clearable
                  filterable
                  allow-create
                  default-first-option
                  :placeholder="`留空使用本机 ${runtimeDisplayName} 默认`"
                  data-test="sub-agent-reasoning-effort"
                  style="width: 100%"
                >
                  <el-option v-for="level in reasoningLevels" :key="level" :label="level" :value="level" />
                </el-select>
              </el-form-item>
              <el-form-item v-if="isCodex" label="上下文窗口 Token">
                <el-input-number
                  v-model="form.contextWindowTokens"
                  :min="1"
                  :max="10000000"
                  :step="1000"
                  controls-position="right"
                  placeholder="留空使用默认"
                  data-test="sub-agent-context-window"
                  style="width: 100%"
                />
              </el-form-item>
            </div>
            <small class="field-hint runtime-hint">
              默认直接使用本机已安装的 Codex CLI（codex）或 Antigravity CLI（agy）登录态与配置；模型、思考等级均可留空，留空时使用对应 CLI 默认值。
            </small>

            <el-form-item label="工作区访问分级" required>
              <el-select
                v-model="form.workspaceAccess"
                data-test="sub-agent-workspace-access"
                style="width: 100%"
              >
                <el-option
                  v-for="item in workspaceAccessOptions"
                  :key="item.value"
                  :label="item.label"
                  :value="item.value"
                />
              </el-select>
              <small class="field-hint">
                READ_ONLY 强制只读沙箱；ISOLATED_WRITE 在独立 Git Worktree 分支修改代码并串行预检合入。
                若本机开启 CODEX_SANDBOX_BYPASS=true 或 ANTIGRAVITY_SANDBOX_BYPASS=true，操作系统沙箱不会拦截跨目录写入。
              </small>
            </el-form-item>

            <section class="config-section">
              <div class="section-header">
                <strong>Skills</strong>
                <div class="picker-actions">
                  <el-select
                    v-model="pickedSkillKey"
                    filterable
                    clearable
                    size="small"
                    placeholder="从目录选择 Skill"
                    data-test="sub-agent-skill-picker"
                    style="width: 220px"
                    @change="onPickSkill"
                  >
                    <el-option
                      v-for="item in catalogSkills"
                      :key="`${item.identifier}@${item.version}`"
                      :label="`${item.identifier} (${item.version})`"
                      :value="`${item.identifier}@${item.version}`"
                    />
                  </el-select>
                  <el-button text type="primary" @click="form.skills.push(emptyCapability())">添加</el-button>
                </div>
              </div>
              <div v-for="(skill, index) in form.skills" :key="`skill-${index}`" class="reference-row">
                <el-input v-model="skill.identifier" placeholder="Skill ID" />
                <el-input v-model="skill.version" placeholder="精确版本" />
                <el-checkbox v-model="skill.required">必需</el-checkbox>
                <el-button text type="danger" @click="form.skills.splice(index, 1)">删除</el-button>
              </div>
            </section>

            <section class="config-section">
              <div class="section-header">
                <strong>MCP Servers</strong>
                <div class="picker-actions">
                  <el-select
                    v-model="pickedMcpKey"
                    filterable
                    clearable
                    size="small"
                    placeholder="从目录选择 MCP"
                    data-test="sub-agent-mcp-picker"
                    style="width: 220px"
                    @change="onPickMcp"
                  >
                    <el-option
                      v-for="item in catalogMcpServers"
                      :key="`${item.identifier}@${item.version}`"
                      :label="`${item.identifier} (${item.version})`"
                      :value="`${item.identifier}@${item.version}`"
                    />
                  </el-select>
                  <el-button text type="primary" @click="form.mcpServers.push(emptyCapability())">添加</el-button>
                </div>
              </div>
              <div v-for="(server, index) in form.mcpServers" :key="`mcp-${index}`" class="reference-row">
                <el-input v-model="server.identifier" placeholder="MCP Server ID" />
                <el-input v-model="server.version" placeholder="精确版本" />
                <el-checkbox v-model="server.required">必需</el-checkbox>
                <el-button text type="danger" @click="form.mcpServers.splice(index, 1)">删除</el-button>
              </div>
            </section>

            <section v-if="isCodex" class="config-section">
              <div class="section-header">
                <strong>Hooks</strong>
                <el-button text type="primary" @click="form.hooks.push(emptyHook())">添加</el-button>
              </div>
              <div v-for="(hook, index) in form.hooks" :key="`hook-${index}`" class="hook-row">
                <div class="grid three">
                  <el-input v-model="hook.identifier" placeholder="Hook ID" />
                  <el-select v-model="hook.event" filterable>
                    <el-option v-for="event in hookEvents" :key="event" :label="event" :value="event" />
                  </el-select>
                  <el-input-number v-model="hook.timeoutSeconds" :min="1" :max="600" />
                </div>
                <el-input v-model="hook.matcher" placeholder="Matcher，默认 .*" />
                <el-input
                  v-model="hook.script"
                  type="textarea"
                  :rows="4"
                  placeholder="command hook 脚本，发布后随版本冻结"
                />
                <el-button text type="danger" @click="form.hooks.splice(index, 1)">删除 Hook</el-button>
              </div>
            </section>
            <div v-else class="field-hint hooks-disabled-hint">
              Antigravity CLI 暂不支持 command hooks。
            </div>

            <el-form-item label="全局提示词">
              <el-input
                v-model="form.globalPrompt"
                type="textarea"
                :autosize="{ minRows: 7, maxRows: 18 }"
                maxlength="32768"
                show-word-limit
              />
            </el-form-item>

            <section v-if="!createMode" class="config-section">
              <div class="section-header"><strong>用户授权</strong></div>
              <el-select v-model="allowedUserIds" multiple filterable placeholder="选择可使用的用户">
                <el-option
                  v-for="user in users"
                  :key="user.id"
                  :label="`${user.username} · ${user.role}`"
                  :value="user.id"
                />
              </el-select>
              <el-button class="grant-save" :loading="granting" @click="saveGrants">保存授权</el-button>
            </section>
          </el-form>

          <el-alert
            v-if="validationMessage"
            class="status-alert"
            type="success"
            :closable="false"
            :title="validationMessage"
            show-icon
          />

          <div class="actions">
            <el-button :loading="saving" type="primary" @click="saveDraft">保存草稿</el-button>
            <el-button :loading="validating" :disabled="createMode" @click="validateConfiguration">验证</el-button>
            <el-button :loading="publishing" :disabled="createMode" @click="publish">发布</el-button>
            <el-button
              v-if="!createMode && selectedRecord?.publishedRevision"
              :loading="toggling"
              :type="selectedRecord.enabled ? 'warning' : 'success'"
              plain
              @click="toggleEnabled"
            >
              {{ selectedRecord.enabled ? '停用' : '启用' }}
            </el-button>
            <el-button
              v-if="!createMode && selectedRecord"
              :loading="deleting"
              type="danger"
              plain
              data-test="sub-agent-delete-btn"
              @click="deleteCurrent"
            >
              删除
            </el-button>
          </div>

          <section v-if="selectedRecord?.revisions.length" class="history-section">
            <strong>已发布版本</strong>
            <el-table :data="[...selectedRecord.revisions].reverse()" size="small">
              <el-table-column prop="revision" label="版本" width="80" />
              <el-table-column prop="publishedBy" label="发布人" min-width="180" />
              <el-table-column prop="publishedAt" label="发布时间" min-width="180">
                <template #default="scope">{{ formatTime(scope.row.publishedAt) }}</template>
              </el-table-column>
              <el-table-column prop="configHash" label="配置 Hash" min-width="300" />
            </el-table>
          </section>
        </el-card>
      </div>
    </div>
  </admin-shell>
</template>

<script setup lang="ts">
import { computed, reactive, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import AdminShell from '../AdminShell.vue';
import {
  createSubAgentAdminApi,
  type SubAgentAdminInput,
  type SubAgentAdminView,
  type SubAgentCapabilityInput,
  type SubAgentHookInput,
  type SubAgentRuntimeType,
  type SubAgentWorkspaceAccess,
} from '../api/sub-agents.js';
import {
  listCapabilityCatalog,
  type ModeCapabilityCatalogItem,
} from '../../api/mode.js';
import { workspaceAccessLabel } from '../../lib/delegation-state.js';

interface AdminUser {
  id: string;
  username: string;
  role: string;
}

const api = createSubAgentAdminApi();
const records = ref<SubAgentAdminView[]>([]);
const users = ref<AdminUser[]>([]);
const catalogItems = ref<ModeCapabilityCatalogItem[]>([]);
const pickedSkillKey = ref('');
const pickedMcpKey = ref('');
const selectedId = ref('');
const createMode = ref(true);
const loading = ref(false);
const saving = ref(false);
const validating = ref(false);
const publishing = ref(false);
const toggling = ref(false);
const deleting = ref(false);
const granting = ref(false);
const validationMessage = ref('');
const allowedUserIds = ref<string[]>([]);
const runtimeOptions: Array<{ value: SubAgentRuntimeType; label: string }> = [
  { value: 'CODEX', label: 'Codex CLI（本机 codex）' },
  { value: 'ANTIGRAVITY', label: 'Antigravity CLI（本机 agy）' },
];
const codexReasoningLevels = ['minimal', 'low', 'medium', 'high', 'xhigh'];
const antigravityReasoningLevels = ['none', 'low', 'medium', 'high', 'xhigh', 'max'];
const hookEvents = [
  'SessionStart', 'SessionEnd', 'UserPromptSubmit', 'PreToolUse',
  'PostToolUse', 'Stop', 'Interrupt',
];
const workspaceAccessOptions: Array<{ value: SubAgentWorkspaceAccess; label: string }> = [
  { value: 'READ_ONLY', label: '只读分析（READ_ONLY）' },
  { value: 'ISOLATED_WRITE', label: '隔离分支写代码（ISOLATED_WRITE）' },
  { value: 'INHERIT_YOLO', label: '兼容旧模式（INHERIT_YOLO）' },
];
const form = reactive<SubAgentAdminInput>(emptyInput());
const isCodex = computed(() => form.agentType === 'CODEX');
const runtimeDisplayName = computed(() => (isCodex.value ? 'Codex' : 'Antigravity'));
const reasoningLevels = computed(() => (isCodex.value ? codexReasoningLevels : antigravityReasoningLevels));
const selectedRecord = computed(() => records.value.find(value => value.id === selectedId.value) ?? null);
const catalogSkills = computed(() => catalogItems.value.filter(item => item.kind === 'SKILL'));
const catalogMcpServers = computed(() => catalogItems.value.filter(item => item.kind === 'MCP_SERVER'));

function appendFromPicker(target: SubAgentCapabilityInput[], key: string): void {
  if (!key) return;
  const sep = key.lastIndexOf('@');
  if (sep <= 0) return;
  const identifier = key.slice(0, sep);
  const version = key.slice(sep + 1);
  if (target.some(item => item.identifier === identifier)) return;
  target.push({ identifier, version, required: true });
}

function onPickSkill(key: string): void {
  appendFromPicker(form.skills, key);
  pickedSkillKey.value = '';
}

function onPickMcp(key: string): void {
  appendFromPicker(form.mcpServers, key);
  pickedMcpKey.value = '';
}

async function load(): Promise<void> {
  loading.value = true;
  try {
    const [definitions, adminUsers, catalog] = await Promise.all([
      api.list(),
      fetch('/api/admin-users').then(response => {
        if (!response.ok) throw new Error(`HTTP ${response.status}`);
        return response.json() as Promise<AdminUser[]>;
      }),
      listCapabilityCatalog().catch(() => [] as ModeCapabilityCatalogItem[]),
    ]);
    records.value = definitions;
    users.value = Array.isArray(adminUsers) ? adminUsers : [];
    catalogItems.value = Array.isArray(catalog) ? catalog : [];
    const current = records.value.find(value => value.id === selectedId.value);
    if (current) selectRecord(current);
    else if (records.value[0]) selectRecord(records.value[0]);
    else startCreate();
  } catch (error) {
    ElMessage.error(messageOf(error, '加载子 Agent 失败'));
  } finally {
    loading.value = false;
  }
}

function startCreate(): void {
  createMode.value = true;
  selectedId.value = '';
  Object.assign(form, emptyInput());
  allowedUserIds.value = [];
  validationMessage.value = '';
}

function selectRecord(record: SubAgentAdminView): void {
  createMode.value = false;
  selectedId.value = record.id;
  Object.assign(form, {
    agentType: record.agentType || 'CODEX',
    mentionName: record.mentionName,
    displayName: record.displayName,
    description: record.description,
    model: record.model || '',
    reasoningEffort: record.reasoningEffort || '',
    contextWindowTokens: record.contextWindowTokens ?? null,
    workspaceAccess: record.workspaceAccess || 'INHERIT_YOLO',
    skills: record.skills.map(value => ({ ...value })),
    mcpServers: record.mcpServers.map(value => ({ ...value })),
    hooks: record.hooks.map(value => ({ ...value })),
    globalPrompt: record.globalPrompt,
  });
  allowedUserIds.value = [...record.allowedUserIds];
  validationMessage.value = '';
}

async function saveDraft(): Promise<SubAgentAdminView | null> {
  saving.value = true;
  try {
    const saved = createMode.value
      ? await api.create(payload())
      : await api.saveDraft(selectedId.value, selectedRecord.value?.version ?? 0, payload());
    await reloadAndSelect(saved.id);
    ElMessage.success('草稿已保存');
    return saved;
  } catch (error) {
    ElMessage.error(messageOf(error, '保存草稿失败'));
    return null;
  } finally {
    saving.value = false;
  }
}

async function validateConfiguration(): Promise<void> {
  validating.value = true;
  try {
    const saved = await saveDraft();
    if (!saved) return;
    const result = await api.validate(saved.id);
    validationMessage.value = [
      '本地配置校验通过',
      '归档能力校验通过',
      result.agentType === 'ANTIGRAVITY' ? '复用本机 Antigravity CLI' : '复用本机 Codex CLI',
    ].join(' · ');
  } catch (error) {
    validationMessage.value = '';
    ElMessage.error(messageOf(error, '配置验证失败'));
  } finally {
    validating.value = false;
  }
}

async function publish(): Promise<void> {
  publishing.value = true;
  try {
    const saved = await saveDraft();
    if (!saved) return;
    await api.publish(saved.id, saved.version);
    await reloadAndSelect(saved.id);
    ElMessage.success('已发布不可变配置版本');
  } catch (error) {
    ElMessage.error(messageOf(error, '发布失败'));
  } finally {
    publishing.value = false;
  }
}

async function toggleEnabled(): Promise<void> {
  const current = selectedRecord.value;
  if (!current) return;
  toggling.value = true;
  try {
    await api.setEnabled(current.id, current.version, !current.enabled);
    await reloadAndSelect(current.id);
  } catch (error) {
    ElMessage.error(messageOf(error, '更新启停状态失败'));
  } finally {
    toggling.value = false;
  }
}

async function deleteCurrent(): Promise<void> {
  const current = selectedRecord.value;
  if (!current) return;
  try {
    await ElMessageBox.confirm(
      `确定删除子 Agent「@${current.mentionName}」（${current.displayName}）？`
      + '删除后不可恢复，历史会话快照不受影响。',
      '删除确认',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' },
    );
  } catch {
    return;
  }
  deleting.value = true;
  try {
    await api.remove(current.id, current.version);
    ElMessage.success('子 Agent 已删除');
    records.value = await api.list();
    if (records.value[0]) selectRecord(records.value[0]);
    else startCreate();
  } catch (error) {
    ElMessage.error(messageOf(error, '删除子 Agent 失败'));
  } finally {
    deleting.value = false;
  }
}

async function saveGrants(): Promise<void> {
  const current = selectedRecord.value;
  if (!current) return;
  granting.value = true;
  try {
    await api.replaceGrants(current.id, current.version, allowedUserIds.value);
    await reloadAndSelect(current.id);
    ElMessage.success('授权已保存');
  } catch (error) {
    ElMessage.error(messageOf(error, '保存授权失败'));
  } finally {
    granting.value = false;
  }
}

async function reloadAndSelect(id: string): Promise<void> {
  records.value = await api.list();
  const record = records.value.find(value => value.id === id);
  if (record) selectRecord(record);
}

function payload(): SubAgentAdminInput {
  return {
    agentType: form.agentType,
    mentionName: form.mentionName.trim(),
    displayName: form.displayName.trim(),
    description: form.description.trim(),
    model: (form.model || '').trim(),
    reasoningEffort: (form.reasoningEffort || '').trim(),
    contextWindowTokens: isCodex.value ? (form.contextWindowTokens ?? null) : null,
    workspaceAccess: form.workspaceAccess,
    skills: form.skills.map(normalizeCapability),
    mcpServers: form.mcpServers.map(normalizeCapability),
    hooks: isCodex.value
      ? form.hooks.map(hook => ({
        identifier: hook.identifier.trim(),
        event: hook.event,
        matcher: hook.matcher.trim() || '.*',
        timeoutSeconds: hook.timeoutSeconds || 30,
        script: hook.script,
      }))
      : [],
    globalPrompt: form.globalPrompt,
  };
}

function normalizeCapability(value: SubAgentCapabilityInput): SubAgentCapabilityInput {
  return {
    identifier: value.identifier.trim(),
    version: value.version.trim(),
    required: Boolean(value.required),
  };
}

function emptyInput(): SubAgentAdminInput {
  return {
    agentType: 'CODEX',
    mentionName: '',
    displayName: '',
    description: '',
    model: '',
    reasoningEffort: '',
    contextWindowTokens: null,
    workspaceAccess: 'READ_ONLY',
    skills: [],
    mcpServers: [],
    hooks: [],
    globalPrompt: '',
  };
}

function emptyCapability(): SubAgentCapabilityInput {
  return { identifier: '', version: '', required: false };
}

function emptyHook(): SubAgentHookInput {
  return { identifier: '', event: 'PreToolUse', matcher: '.*', timeoutSeconds: 30, script: '' };
}

function runtimeTagLabel(agentType?: string): string {
  return agentType === 'ANTIGRAVITY' ? 'Antigravity' : 'Codex';
}

function workspaceTagLabel(access?: string): string {
  return workspaceAccessLabel(access);
}

function workspaceTagType(access?: string): 'success' | 'warning' | 'info' {
  if (access === 'ISOLATED_WRITE') return 'warning';
  if (access === 'READ_ONLY') return 'success';
  return 'info';
}

function messageOf(error: unknown, fallback: string): string {
  return error instanceof Error && error.message ? error.message : fallback;
}

function formatTime(value: string): string {
  return value ? new Date(value).toLocaleString('zh-CN', { hour12: false }) : '-';
}
</script>

<style scoped>
.sub-agent-view { max-width: 1440px; }
.page-heading, .card-header, .heading-actions, .section-header { display: flex; align-items: center; gap: 10px; }
.page-heading, .card-header, .section-header { justify-content: space-between; }
.page-heading { margin-bottom: 16px; }
.page-heading h2 { margin: 0 0 6px; }
.page-heading p, .muted { margin: 0; color: var(--el-text-color-secondary); }
.field-hint { display: block; margin-top: 6px; font-size: 12px; line-height: 1.5; color: var(--el-text-color-secondary); }
.runtime-hint { margin: -8px 0 16px; }
.hooks-disabled-hint { margin: 10px 0 14px; }
.editor-layout { display: grid; grid-template-columns: 300px minmax(0, 1fr); gap: 14px; }
.list-card :deep(.el-card__body) { padding: 8px; }
.list-title { padding: 8px; font-weight: 700; }
.definition-row {
  width: 100%; display: flex; align-items: center; gap: 8px; padding: 10px;
  border: 0; border-bottom: 1px solid var(--el-border-color-lighter);
  background: transparent; text-align: left; cursor: pointer;
}
.definition-row.selected { background: var(--el-fill-color-light); }
.definition-row span:first-child { flex: 1; display: grid; }
.definition-row small { color: var(--el-text-color-secondary); }
.grid { display: grid; gap: 12px; }
.grid.two { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.grid.three { grid-template-columns: repeat(3, minmax(0, 1fr)); }
.config-section { margin: 14px 0; padding: 12px; border: 1px solid var(--el-border-color-lighter); border-radius: 8px; }
.reference-row { display: grid; grid-template-columns: minmax(180px, 1fr) minmax(120px, 220px) auto auto; gap: 8px; margin-top: 8px; }
.hook-row { display: grid; gap: 8px; margin-top: 12px; padding-top: 12px; border-top: 1px dashed var(--el-border-color); }
.grant-save { margin-top: 10px; }
.status-alert { margin-top: 12px; }
.actions { display: flex; justify-content: flex-end; flex-wrap: wrap; gap: 10px; }
.history-section { display: grid; gap: 10px; margin-top: 18px; }
@media (max-width: 1000px) {
  .editor-layout, .grid.two, .grid.three, .reference-row { grid-template-columns: 1fr; }
}
</style>
