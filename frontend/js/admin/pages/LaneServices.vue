<template>
  <admin-shell active="lane-services" @ready="onReady">
    <div class="ls-page">
      <header class="ls-header">
        <div>
          <h1 class="ls-title">Lane 服务注册表与活跃槽位</h1>
          <p class="ls-desc">维护多仓隔离服务的端口基址、env 模板与分层检查命令，支持导入 services.json 并管理活跃 Lane。</p>
        </div>
        <div class="ls-actions">
          <el-button size="small" :loading="loading" @click="refreshAll">
            <el-icon><refresh /></el-icon>
            <span>刷新</span>
          </el-button>
          <el-button size="small" data-test="open-import-dialog-btn" @click="importDialogVisible = true">
            <el-icon><upload /></el-icon>
            <span>导入 services.json</span>
          </el-button>
          <el-button type="primary" size="small" data-test="create-service-btn" @click="openCreateDialog">
            <el-icon><plus /></el-icon>
            <span>新增服务</span>
          </el-button>
        </div>
      </header>

      <el-alert
        v-if="portWarnings.length > 0"
        type="warning"
        show-icon
        :closable="false"
        title="检测到启用的服务存在 portBase % 10 冲突提示"
        data-test="port-modulo-warning"
        class="ls-alert"
      >
        <ul class="ls-warning-list">
          <li v-for="(w, idx) in portWarnings" :key="idx">{{ w }}</li>
        </ul>
      </el-alert>

      <el-tabs v-model="activeTab" type="border-card">
        <el-tab-pane :label="'服务注册表 (' + services.length + ')'" name="services">
          <el-table v-loading="loading" :data="services" stripe style="width: 100%;" data-test="lane-services-table">
            <el-table-column prop="serviceId" label="服务 ID" min-width="180">
              <template #default="{ row }">
                <span class="ls-mono">{{ row.serviceId }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="displayName" label="名称" min-width="140" />
            <el-table-column prop="kind" label="类型" width="96">
              <template #default="{ row }">
                <el-tag size="small" effect="plain">{{ row.kind || 'generic' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="repoPath" label="主仓路径" min-width="220">
              <template #default="{ row }">
                <span class="ls-mono ls-path">{{ row.repoPath }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="baseBranch" label="基准分支" width="110" />
            <el-table-column prop="portBase" label="基准端口" width="100">
              <template #default="{ row }">
                <span class="ls-mono">{{ row.portBase ?? '—' }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="sharedEnvKey" label="L2 锁键" width="120">
              <template #default="{ row }">
                <span class="ls-mono">{{ row.sharedEnvKey || '—' }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="enabled" label="状态" width="84">
              <template #default="{ row }">
                <el-tag size="small" :type="row.enabled ? 'success' : 'info'">
                  {{ row.enabled ? '启用' : '停用' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="136" fixed="right">
              <template #default="{ row }">
                <el-button link size="small" type="primary" @click="openEditDialog(row)">编辑</el-button>
                <el-button link size="small" type="danger" @click="onDeleteService(row)">删除</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane :label="'活跃 Lane (' + activeLanesCount + ')'" name="lanes">
          <el-table v-loading="loading" :data="lanes" stripe style="width: 100%;" data-test="active-lanes-table">
            <el-table-column prop="slot" label="槽位" width="76">
              <template #default="{ row }">
                <el-tag size="small" type="primary" effect="dark">#{{ row.slot }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="vibeTag" label="vibe-tag" min-width="160">
              <template #default="{ row }">
                <span class="ls-mono">{{ row.vibeTag }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="status" label="状态" width="110">
              <template #default="{ row }">
                <el-tag size="small" :type="laneStatusMeta(row.status).tone">
                  {{ laneStatusMeta(row.status).label }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="planId" label="关联任务" min-width="160">
              <template #default="{ row }">
                <a :href="'/workflows.html?planId=' + encodeURIComponent(row.planId)" class="ls-link ls-mono">
                  {{ row.planId }}
                </a>
              </template>
            </el-table-column>
            <el-table-column label="已分配端口" min-width="200">
              <template #default="{ row }">
                <div class="ls-port-tags">
                  <el-tag
                    v-for="p in formatAllocatedPorts(row.allocatedPorts)"
                    :key="p.serviceId"
                    size="small"
                    type="info"
                    effect="plain"
                    class="ls-mono"
                  >
                    {{ p.serviceId }}:{{ p.port }}
                  </el-tag>
                  <span v-if="formatAllocatedPorts(row.allocatedPorts).length === 0">—</span>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="120" fixed="right">
              <template #default="{ row }">
                <el-button
                  v-if="canReleaseLane(row.status, true)"
                  link
                  size="small"
                  type="danger"
                  @click="onReleaseLane(row)"
                >
                  释放
                </el-button>
                <span v-else class="ls-muted">—</span>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </div>

    <!-- 新增/编辑服务弹窗 -->
    <el-dialog
      v-model="serviceDialogVisible"
      :title="editingService ? '编辑 Lane 服务' : '新增 Lane 服务'"
      width="640px"
      top="5vh"
      append-to-body
      destroy-on-close
      data-test="lane-service-dialog"
    >
      <div class="ls-dialog-body">
        <el-form label-position="top" size="default">
        <div class="ls-form-grid">
          <el-form-item label="服务唯一标识（serviceId）" required>
            <el-input v-model="draft.serviceId" :disabled="editingService" placeholder="vv-order-service" />
            <div v-if="formErrors.serviceId" class="ls-err">{{ formErrors.serviceId }}</div>
          </el-form-item>
          <el-form-item label="展示名称" required>
            <el-input v-model="draft.displayName" placeholder="订单服务" />
            <div v-if="formErrors.displayName" class="ls-err">{{ formErrors.displayName }}</div>
          </el-form-item>
        </div>
        <div class="ls-form-grid">
          <el-form-item label="服务类型">
            <el-select v-model="draft.kind" style="width: 100%;">
              <el-option label="java" value="java" />
              <el-option label="node" value="node" />
              <el-option label="frontend" value="frontend" />
              <el-option label="generic" value="generic" />
            </el-select>
          </el-form-item>
          <el-form-item label="基准分支" required>
            <el-input v-model="draft.baseBranch" placeholder="master" />
            <div v-if="formErrors.baseBranch" class="ls-err">{{ formErrors.baseBranch }}</div>
          </el-form-item>
        </div>
        <el-form-item label="主仓库绝对路径（须命中白名单根目录）" required>
          <el-input v-model="draft.repoPath" placeholder="/Users/vv/workspace/vv-order-service" />
          <div v-if="formErrors.repoPath" class="ls-err">{{ formErrors.repoPath }}</div>
        </el-form-item>
        <div class="ls-form-grid">
          <el-form-item label="基准端口（偏移 +slot*10）">
            <el-input-number v-model="draft.portBase" :min="1" :max="65535" controls-position="right" style="width: 100%;" />
            <div v-if="formErrors.portBase" class="ls-err">{{ formErrors.portBase }}</div>
          </el-form-item>
          <el-form-item label="env 文件相对路径">
            <el-input v-model="draft.envFile" placeholder=".env.local" />
          </el-form-item>
        </div>
        <div class="ls-form-grid">
          <el-form-item label="L2 共享环境锁键">
            <el-input v-model="draft.sharedEnvKey" placeholder="bj-vv-test" />
          </el-form-item>
          <el-form-item label="启用状态">
            <el-switch v-model="draft.enabled" active-text="启用" inactive-text="停用" />
          </el-form-item>
        </div>
        <el-form-item label="env 模板 JSON（支持 {tag}/{port}/{port:<serviceId>}）">
          <el-input v-model="draft.envTemplatesText" type="textarea" :rows="3" />
          <div v-if="formErrors.envTemplatesText" class="ls-err">{{ formErrors.envTemplatesText }}</div>
        </el-form-item>
        <el-form-item label="shellEnv 模板 JSON">
          <el-input v-model="draft.shellEnvTemplatesText" type="textarea" :rows="3" />
          <div v-if="formErrors.shellEnvTemplatesText" class="ls-err">{{ formErrors.shellEnvTemplatesText }}</div>
        </el-form-item>
        <el-form-item label="L0 检查命令（每行一条）">
          <el-input v-model="draft.l0ChecksText" type="textarea" :rows="2" />
        </el-form-item>
        <el-form-item label="L1 检查命令（每行一条）">
          <el-input v-model="draft.l1ChecksText" type="textarea" :rows="2" />
        </el-form-item>
          <el-form-item label="L2 检查命令（每行一条，FIFO 互斥锁）">
            <el-input v-model="draft.l2ChecksText" type="textarea" :rows="2" />
          </el-form-item>
        </el-form>
      </div>
      <template #footer>
        <el-button @click="serviceDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" data-test="service-save-btn" @click="onSaveService">保存</el-button>
      </template>
    </el-dialog>

    <!-- 导入 services.json 弹窗 -->
    <el-dialog
      v-model="importDialogVisible"
      title="导入 services.json"
      width="680px"
      top="5vh"
      append-to-body
      destroy-on-close
      data-test="lane-service-import-dialog"
    >
      <el-form label-position="top">
        <el-form-item label="方式一：服务端白名单文件路径（可选）">
          <el-input
            v-model="importPath"
            placeholder="/Users/vv/workspace/ai-flow-workspace/services.json"
            data-test="import-path-input"
          />
        </el-form-item>
        <el-form-item label="方式二：直接粘贴 services.json 内容（实时预览）">
          <el-input
            v-model="importContent"
            type="textarea"
            :rows="7"
            placeholder='{"services":[{"id":"vv-api","repo_path":"/repos/vv-api","base_branch":"master","port_base":9201}]}'
            data-test="import-content-input"
          />
        </el-form-item>
      </el-form>

      <div v-if="importPreview" class="ls-preview" data-test="import-preview-panel">
        <el-alert
          v-if="!importPreview.valid"
          type="error"
          :closable="false"
          :title="importPreview.errors.join('；')"
        />
        <template v-else>
          <div class="ls-preview-head">预览：解析到 {{ importPreview.entries.length }} 条服务配置</div>
          <el-alert
            v-if="importPreview.warnings.length > 0"
            type="warning"
            :closable="false"
            title="导入预警"
            class="ls-alert"
          >
            <ul class="ls-warning-list">
              <li v-for="(w, idx) in importPreview.warnings" :key="idx">{{ w }}</li>
            </ul>
          </el-alert>
        </template>
      </div>

      <template #footer>
        <el-button @click="importDialogVisible = false">取消</el-button>
        <el-button
          type="primary"
          :loading="importing"
          data-test="import-submit-btn"
          @click="onImport"
        >
          执行导入
        </el-button>
      </template>
    </el-dialog>
  </admin-shell>
</template>

<script>
import { computed, reactive, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { ApiError } from '../../api/client.js';
import {
  createAdminLaneService,
  deleteAdminLaneService,
  importAdminLaneServices,
  listAdminLaneServices,
  listLanes,
  releaseLane,
  updateAdminLaneService,
} from '../../api/workflow.js';
import {
  canReleaseLane,
  createEmptyServiceDraft,
  detectPortBaseModuloCollisions,
  formatAllocatedPorts,
  isActiveLaneStatus,
  laneStatusMeta,
  parseServicesJsonPreview,
  serviceProfileToDraft,
  validateServiceDraft,
} from '../../lib/lane-services.js';

export default {
  name: 'LaneServicesPage',
  setup() {
    const activeTab = ref('services');
    const loading = ref(false);
    const saving = ref(false);
    const importing = ref(false);
    const services = ref([]);
    const lanes = ref([]);

    const serviceDialogVisible = ref(false);
    const editingService = ref(false);
    const draft = reactive(createEmptyServiceDraft());
    const formErrors = reactive({});

    const importDialogVisible = ref(false);
    const importPath = ref('');
    const importContent = ref('');

    const portWarnings = computed(() => detectPortBaseModuloCollisions(services.value));
    const activeLanesCount = computed(
      () => lanes.value.filter((l) => isActiveLaneStatus(l.status)).length,
    );
    const importPreview = computed(() => {
      if (!importContent.value.trim()) return null;
      return parseServicesJsonPreview(importContent.value);
    });

    async function refreshAll() {
      loading.value = true;
      try {
        const [svcList, laneList] = await Promise.all([
          listAdminLaneServices(),
          listLanes(),
        ]);
        services.value = Array.isArray(svcList) ? svcList : [];
        lanes.value = Array.isArray(laneList) ? laneList : [];
      } catch (err) {
        ElMessage.error(err instanceof Error ? err.message : '加载 Lane 服务配置失败');
      } finally {
        loading.value = false;
      }
    }

    function onReady() {
      refreshAll();
    }

    function clearErrors() {
      for (const key of Object.keys(formErrors)) delete formErrors[key];
    }

    function openCreateDialog() {
      editingService.value = false;
      Object.assign(draft, createEmptyServiceDraft());
      clearErrors();
      serviceDialogVisible.value = true;
    }

    function openEditDialog(row) {
      editingService.value = true;
      Object.assign(draft, serviceProfileToDraft(row));
      clearErrors();
      serviceDialogVisible.value = true;
    }

    async function onSaveService() {
      clearErrors();
      const check = validateServiceDraft(draft);
      if (!check.valid || !check.request) {
        Object.assign(formErrors, check.errors);
        return;
      }
      saving.value = true;
      try {
        if (editingService.value) {
          await updateAdminLaneService(check.request.serviceId, check.request);
          ElMessage.success('服务配置已更新');
        } else {
          await createAdminLaneService(check.request);
          ElMessage.success('服务配置已创建');
        }
        serviceDialogVisible.value = false;
        await refreshAll();
      } catch (err) {
        ElMessage.error(err instanceof Error ? err.message : '保存失败');
      } finally {
        saving.value = false;
      }
    }

    async function onDeleteService(row) {
      try {
        await ElMessageBox.confirm(
          `确认删除服务配置「${row.serviceId}」？若被活跃 Lane 引用，服务端将拒绝删除（409）。`,
          '确认删除服务',
          { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' },
        );
      } catch {
        return;
      }
      try {
        await deleteAdminLaneService(row.serviceId);
        ElMessage.success('已删除');
        await refreshAll();
      } catch (err) {
        if (err instanceof ApiError && err.status === 409) {
          ElMessage.warning(err.message || '该服务仍被活跃 Lane 引用，禁止删除');
          return;
        }
        ElMessage.error(err instanceof Error ? err.message : '删除失败');
      }
    }

    async function onImport() {
      const pathVal = importPath.value.trim();
      const contentVal = importContent.value.trim();
      if (!pathVal && !contentVal) {
        ElMessage.warning('请填写服务端文件路径或粘贴 services.json 内容');
        return;
      }
      if (contentVal && importPreview.value && !importPreview.value.valid) {
        ElMessage.error(importPreview.value.errors.join('；'));
        return;
      }
      importing.value = true;
      try {
        const res = await importAdminLaneServices({
          servicesJsonPath: pathVal || undefined,
          servicesJsonContent: contentVal || undefined,
        });
        const warnCount = res.warnings?.length || 0;
        ElMessage.success(
          `导入完成：新增 ${res.imported || 0} 条，更新 ${res.updated || 0} 条`
          + (warnCount ? `（${warnCount} 条警告）` : ''),
        );
        importDialogVisible.value = false;
        importPath.value = '';
        importContent.value = '';
        await refreshAll();
      } catch (err) {
        ElMessage.error(err instanceof Error ? err.message : '导入失败');
      } finally {
        importing.value = false;
      }
    }

    async function onReleaseLane(row) {
      try {
        await ElMessageBox.confirm(
          `确认强制释放 Lane #${row.slot}（${row.vibeTag}）？请确认对应任务已停止或不再需要该 worktree。`,
          '确认释放 Lane',
          { confirmButtonText: '强制释放', cancelButtonText: '取消', type: 'warning' },
        );
      } catch {
        return;
      }
      try {
        await releaseLane(row.laneId, true);
        ElMessage.success('Lane 已释放');
        await refreshAll();
      } catch (err) {
        ElMessage.error(err instanceof Error ? err.message : '释放失败');
      }
    }

    return {
      activeTab,
      loading,
      saving,
      importing,
      services,
      lanes,
      portWarnings,
      activeLanesCount,
      serviceDialogVisible,
      editingService,
      draft,
      formErrors,
      importDialogVisible,
      importPath,
      importContent,
      importPreview,
      onReady,
      refreshAll,
      openCreateDialog,
      openEditDialog,
      onSaveService,
      onDeleteService,
      onImport,
      onReleaseLane,
      laneStatusMeta,
      canReleaseLane,
      formatAllocatedPorts,
    };
  },
};
</script>

<style scoped>
.ls-page {
  display: grid;
  gap: 14px;
}
.ls-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.ls-title {
  margin: 0;
  font-size: 18px;
  color: var(--aw-text-primary);
}
.ls-desc {
  margin: 4px 0 0;
  font-size: 12.5px;
  color: var(--aw-text-tertiary);
}
.ls-actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}
.ls-alert {
  margin-bottom: 4px;
}
.ls-warning-list {
  margin: 4px 0 0;
  padding-left: 18px;
  font-size: 12px;
}
.ls-form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}
.ls-err {
  margin-top: 3px;
  font-size: 12px;
  color: var(--aw-danger);
}
.ls-mono {
  font-family: var(--aw-font-mono);
  font-size: 12px;
}
.ls-path {
  word-break: break-all;
}
.ls-port-tags {
  display: flex;
  gap: 4px;
  flex-wrap: wrap;
}
.ls-link {
  color: var(--aw-accent);
  text-decoration: none;
}
.ls-link:hover {
  text-decoration: underline;
}
.ls-muted {
  color: var(--aw-text-muted);
}
.ls-preview {
  display: grid;
  gap: 8px;
}
.ls-preview-head {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--aw-text-primary);
}
.ls-dialog-body {
  max-height: 68vh;
  overflow-y: auto;
  padding-right: 6px;
}
@media (max-width: 720px) {
  .ls-form-grid {
    grid-template-columns: 1fr;
  }
}
</style>
