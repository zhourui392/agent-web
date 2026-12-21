<template>
  <el-container style="height: 100%">
    <!-- ========== 顶栏 ========== -->
    <el-header height="52px" style="padding: 0;">
      <div class="topbar">
        <!-- 侧栏开关（移动端汉堡菜单 / 桌面端折叠切换） -->
        <el-button v-if="isMobile" text class="hamburger-btn" aria-label="展开侧栏" @click="sidebarVisible = !sidebarVisible">
          <el-icon size="20"><fold /></el-icon>
        </el-button>
        <el-tooltip v-else :content="sidebarCollapsed ? '展开侧栏' : '收起侧栏'" placement="bottom">
          <el-button text class="sidebar-toggle-btn" :aria-label="sidebarCollapsed ? '展开侧栏' : '收起侧栏'" @click="toggleSidebar">
            <el-icon size="17">
              <expand v-if="sidebarCollapsed" />
              <fold v-else />
            </el-icon>
          </el-button>
        </el-tooltip>

        <!-- 品牌 -->
        <div class="topbar-brand">
          <span class="aw-brand-mark" aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <path d="M12 3l8 4.5v9L12 21l-8-4.5v-9L12 3z" />
              <path d="M12 12l8-4.5M12 12v9M12 12L4 7.5" />
            </svg>
          </span>
          <span class="logo">Agent Q&amp;A</span>
        </div>
        <div class="divider hidden-mobile"></div>

        <!-- Agent 分段选择 -->
        <el-radio-group
          v-model="agentType"
          size="small"
          :disabled="!!activeSessionId"
          :class="['agent-segment-group', 'hidden-mobile', { 'locked-radio-group': !!activeSessionId }]"
          style="flex-shrink: 0;"
          @change="onAgentTypeChange"
        >
          <el-radio-button
            v-for="agent in displayedAgentOptions"
            :key="agent.type"
            :value="agent.type"
            :disabled="agent.disabled"
          >
            <span>{{ agent.label }}</span>
          </el-radio-button>
        </el-radio-group>

        <!-- 模式切换器（无可用模式时自动隐藏） -->
        <mode-switcher
          v-if="activeRuntimeAvailable && supportsModeSwitch(agentType) && hasAvailableModes"
          :groups="modeGroups"
          :model-value="effectiveModeId"
          :current-label="currentModeLabel"
          :disabled="modeSwitching"
          @update:model-value="onModeChange"
          @manage="onModeManage"
        />

        <div class="divider hidden-mobile"></div>

        <!-- 工作区与分支紧凑组 -->
        <div class="workspace-group">
          <div class="workspace-selector" :title="currentPath || '选择工作目录'" @click="openWorkspaceDialog">
            <el-icon><folder-opened /></el-icon>
            <span class="path">{{ currentPath || '选择工作目录' }}</span>
            <el-icon><arrow-down /></el-icon>
          </div>

          <el-popover v-model:visible="branchPopoverVisible" trigger="click" width="400" placement="bottom-start">
            <template #reference>
              <el-tag
                :type="currentBranch ? 'success' : 'warning'"
                :effect="currentBranch ? 'light' : 'dark'"
                :class="['branch-tag-trigger', { 'branch-tag-attention': !currentBranch }]"
              >
                <svg class="branch-tag-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                  <line x1="6" y1="3" x2="6" y2="15" />
                  <circle cx="18" cy="6" r="3" />
                  <circle cx="6" cy="18" r="3" />
                  <path d="M18 9a9 9 0 0 1-9 9" />
                </svg>
                <span>{{ currentBranch || '请选择分支' }}</span>
              </el-tag>
            </template>
            <div class="branch-popover-header">
              <span>Worktree 分支</span>
              <span v-if="currentBranch" style="font-size: 11px; color: var(--aw-text-tertiary); font-weight: 500;">当前：{{ currentBranch }}</span>
            </div>
            <div class="branch-popover-controls">
              <el-select
                v-model="selectedBranch"
                filterable
                allow-create
                default-first-option
                placeholder="选择或输入分支名"
                style="flex: 1;"
                clearable
                :teleported="false"
                @clear="clearBranch"
              >
                <el-option v-for="b in branchOptions" :key="b" :label="b" :value="b"></el-option>
              </el-select>
              <el-button
                type="primary"
                size="default"
                :loading="switchingBranch"
                :disabled="!selectedBranch || !currentPath"
                @click="switchBranch"
              >
                切换
              </el-button>
              <el-button
                size="default"
                :loading="updatingBranch"
                :disabled="!currentBranch"
                @click="updateBranch"
              >
                更新
              </el-button>
            </div>
            <div v-if="savedBranches.length > 0" class="branch-popover-saved">
              <el-tag
                v-for="b in savedBranches"
                :key="b"
                closable
                size="small"
                :type="b === currentBranch ? 'success' : 'info'"
                :effect="b === selectedBranch ? 'dark' : 'light'"
                :disabled="removingBranch === b"
                :style="{ cursor: 'pointer', outline: b === selectedBranch ? '2px solid var(--aw-accent)' : 'none' }"
                @close="removeSavedBranch(b)"
                @click="selectedBranch = b"
              >
                <template v-if="removingBranch === b">
                  <el-icon class="is-loading" style="margin-right: 4px;"><loading /></el-icon>
                </template>
                {{ b }}
              </el-tag>
            </div>
            <div v-if="switchResult && switchResult.filter(r => r.created).length > 0" class="branch-popover-results">
              <div v-for="r in switchResult.filter(r => r.created)" :key="r.name" class="branch-result-row">
                <el-icon style="color: var(--aw-success);"><circle-check-filled /></el-icon>
                <span>{{ r.name }}</span>
                <span v-if="r.actualBranch && r.actualBranch !== selectedBranch" style="color: var(--aw-warning);">(master)</span>
              </div>
            </div>
            <div v-if="updateResult && updateResult.length > 0" class="branch-popover-results">
              <div v-for="r in updateResult" :key="'upd-' + r.name" class="branch-result-row">
                <el-icon v-if="r.updated" style="color: var(--aw-success);"><circle-check-filled /></el-icon>
                <el-icon v-else-if="r.skipped" style="color: var(--aw-text-muted);"><circle-check-filled /></el-icon>
                <el-icon v-else style="color: var(--aw-danger);"><circle-close-filled /></el-icon>
                <span>{{ r.name }}</span>
                <span :style="{ color: r.updated ? 'var(--aw-success)' : (r.skipped ? 'var(--aw-text-tertiary)' : 'var(--aw-danger)') }">
                  {{ r.reason }}
                </span>
              </div>
            </div>
          </el-popover>
        </div>

        <!-- 顶栏右侧工具按钮组 -->
        <div class="topbar-actions">
          <!-- 并行任务（后端特性可用时显示；不可用/503/404 静默降级） -->
          <el-button
            v-if="workflowsAvailable"
            class="topbar-action-btn topbar-workflows-btn"
            aria-label="并行任务"
            title="并行任务收件箱"
            data-test="topbar-workflows-link"
            @click="goToWorkflows"
          >
            <el-icon><operation /></el-icon>
            <span class="workflows-btn-label">并行任务</span>
            <el-badge
              v-if="workflowsBadgeCount > 0"
              :value="workflowsBadgeCount"
              :max="99"
              data-test="topbar-workflows-badge"
            />
          </el-button>

          <!-- 使用说明 -->
          <el-popover trigger="click" :width="440" placement="bottom-end">
            <template #reference>
              <el-button class="topbar-action-btn" aria-label="使用说明" title="使用说明">
                <el-icon><question-filled /></el-icon>
                <span class="hidden-mobile">使用说明</span>
              </el-button>
            </template>
            <div class="help-guide">
              <div class="help-guide-section">
                <div class="help-guide-title">快速开始</div>
                <ol>
                  <li>点击顶部<b>工作目录</b>，选择项目根路径</li>
                  <li>（可选）点击<b>分支标签</b>切换或更新 worktree</li>
                  <li>在底部提问，<span class="aw-kbd">Enter</span> 发送，<span class="aw-kbd">Ctrl+Enter</span> 换行</li>
                </ol>
              </div>
              <div class="help-guide-section">
                <div class="help-guide-title">输入技巧</div>
                <ul>
                  <li>输入 <span class="aw-kbd">/</span> 呼出命令补全，<span class="aw-kbd">↑↓</span> 选择，<span class="aw-kbd">Tab</span> 填充</li>
                  <li>输入 <span class="aw-kbd">@</span> 指定已发布的子 Agent 协同执行</li>
                  <li>支持点击上传或直接 <span class="aw-kbd">Ctrl+V</span> 粘贴截图；文本附件以路径清单供 AI 读取</li>
                  <li>点击消息左侧回退按钮可从该节点重开并回填内容</li>
                </ul>
              </div>
              <div class="help-guide-section">
                <div class="help-guide-title">历史与协作</div>
                <ul>
                  <li>点击历史条目<b>直接打开续聊</b>；悬停可预览抽屉或删除本人会话</li>
                  <li>会话头条的<b>分享</b>可生成只读公开链接，免登录查看</li>
                </ul>
              </div>
            </div>
          </el-popover>

          <!-- 定时任务 -->
          <el-button
            v-if="canUseScheduledTask"
            class="topbar-action-btn"
            aria-label="定时任务"
            title="定时任务"
            @click="taskManagerVisible = true"
          >
            <el-icon><timer /></el-icon>
            <span class="hidden-mobile">定时任务</span>
            <el-badge v-if="taskList.length" :value="taskList.length" :max="99" />
          </el-button>

          <!-- 管理后台（仅管理员可见） -->
          <el-button
            v-if="isAdmin"
            class="topbar-action-btn"
            aria-label="管理后台"
            title="管理后台"
            @click="goToAdmin"
          >
            <el-icon><monitor /></el-icon>
            <span class="hidden-mobile">管理后台</span>
          </el-button>

          <!-- 当前用户菜单（含 Git 设置与主题切换入口） -->
          <el-dropdown trigger="click" placement="bottom-end" @command="onUserMenuCommand">
            <span class="user-menu-trigger" :title="username || '当前用户'">
              <span class="user-avatar">{{ userInitial }}</span>
              <span class="user-menu-name hidden-mobile">{{ username || '用户' }}</span>
              <el-icon size="12"><arrow-down /></el-icon>
            </span>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="git-settings">
                  <el-icon><setting /></el-icon>
                  Git 身份与凭证设置
                </el-dropdown-item>
                <el-dropdown-item v-if="isAdmin" command="admin">
                  <el-icon><monitor /></el-icon>
                  进入管理后台
                </el-dropdown-item>
                <el-dropdown-item command="theme">
                  <el-icon>
                    <sunny v-if="isDark" />
                    <moon v-else />
                  </el-icon>
                  {{ isDark ? '切换为浅色模式' : '切换为深色模式' }}
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>

          <!-- 登出按钮（保持独立可见以兼容 auth-home E2E） -->
          <el-button
            v-if="authEnabled"
            class="topbar-action-btn"
            aria-label="登出"
            title="登出"
            @click="doLogout"
          >
            <el-icon><switch-button /></el-icon>
            <span class="hidden-mobile">登出</span>
          </el-button>
        </div>
      </div>
    </el-header>

    <el-container style="flex: 1; overflow: hidden;">
      <!-- ========== 侧边栏 - 桌面端（支持折叠） ========== -->
      <el-aside
        v-if="!isMobile"
        width="272px"
        :class="['workspace-aside', { 'is-collapsed': sidebarCollapsed }]"
      >
        <div class="sidebar-header">
          <el-button
            type="primary"
            class="sidebar-new-btn"
            :loading="starting"
            :disabled="!currentPath || selectableAgentOptions.length === 0"
            @click="newConversation"
          >
            <el-icon><plus /></el-icon>
            <span>新对话</span>
          </el-button>
          <div class="sidebar-search-row">
            <el-input
              v-model="historySearch"
              size="small"
              clearable
              placeholder="搜索历史对话..."
            >
              <template #prefix>
                <el-icon><search /></el-icon>
              </template>
            </el-input>
            <el-tooltip content="刷新列表" placement="bottom">
              <el-button size="small" text :loading="historyLoading" aria-label="刷新列表" @click="loadHistory(true)">
                <el-icon><refresh /></el-icon>
              </el-button>
            </el-tooltip>
          </div>
        </div>

        <!-- 历史对话列表（点击条目直接续聊，悬停支持抽屉预览/继续/删除） -->
        <div class="history-list" @scroll="onHistoryScroll">
          <div v-for="group in filteredGroupedHistory" :key="group.label">
            <div class="history-group-title">
              <span>{{ group.label }}</span>
            </div>
            <div
              v-for="h in group.items"
              :key="h.sessionId"
              :class="['history-item', { 'is-active': h.sessionId === activeSessionId }]"
              @click="resumeHistory(h)"
            >
              <div class="history-item-body">
                <div class="history-title">
                  <span class="history-title-text" :title="h.title || '新对话'">{{ h.title || '新对话' }}</span>
                  <el-tag v-if="h.running" class="history-running-tag" size="small" type="warning" effect="plain">运行中</el-tag>
                </div>
                <div class="history-meta">
                  <span v-if="h.agentType" :class="'agent-tag agent-tag-' + h.agentType.toLowerCase()">{{ historyAgentLabel(h) }}</span>
                  <span
                    class="history-meta-text"
                    :title="`${(h.workingDir || '').split('/').pop()} · ${h.messageCount} 条 · ${formatTime(h.createdAt)}`"
                  >
                    {{ (h.workingDir || '').split('/').pop() }} · {{ h.messageCount }} 条 · {{ formatTime(h.createdAt) }}
                  </span>
                </div>
                <div v-if="h.modeDisplayName" class="history-mode-row">
                  <span class="history-mode-tag" :title="h.modeDisplayName">{{ h.modeDisplayName }}</span>
                </div>
              </div>
              <div class="history-item-actions">
                <el-button size="small" text title="抽屉预览" @click.stop="viewHistory(h.sessionId)">
                  <el-icon><component :is="'View'" /></el-icon>
                </el-button>
                <el-button size="small" text type="primary" title="继续对话" @click.stop="resumeHistory(h)">
                  <el-icon><video-play /></el-icon>
                </el-button>
                <el-button v-if="canDelete(h)" size="small" text type="danger" title="删除会话" @click.stop="deleteHistory(h.sessionId)">
                  <el-icon><delete /></el-icon>
                </el-button>
              </div>
            </div>
          </div>
          <div v-if="historyLoading" class="history-footer-hint">加载中...</div>
          <div v-else-if="!historyHasMore && historyList.length > 0 && !historySearch.trim()" class="history-footer-hint">没有更多了</div>
          <div v-if="historySearch.trim() && filteredGroupedHistory.length === 0 && !historyLoading" class="history-search-empty">
            <span>未找到匹配的对话</span>
            <el-button size="small" text type="primary" @click="historySearch = ''">清除筛选</el-button>
          </div>
          <el-empty v-else-if="historyList.length === 0 && !historyLoading" description="暂无历史记录" :image-size="48"></el-empty>
        </div>
      </el-aside>

      <!-- ========== 侧边栏 - 移动端抽屉 ========== -->
      <el-drawer v-if="isMobile" v-model="sidebarVisible" direction="ltr" size="284px" :show-close="false" :with-header="false">
        <div style="display: flex; flex-direction: column; height: 100%; background: var(--aw-bg-sidebar);">
          <!-- Agent 切换（移动端放侧边栏） -->
          <div style="padding: 12px 12px 10px; border-bottom: 1px solid var(--aw-border-subtle);">
            <div style="font-size: 11.5px; color: var(--aw-text-tertiary); margin-bottom: 8px;">Agent {{ activeSessionId ? '（会话进行中）' : '' }}</div>
            <el-radio-group
              v-model="agentType"
              size="small"
              :disabled="!!activeSessionId"
              :class="['agent-segment-group', { 'locked-radio-group': !!activeSessionId }]"
              @change="onAgentTypeChange"
            >
              <el-radio-button
                v-for="agent in displayedAgentOptions"
                :key="agent.type"
                :value="agent.type"
                :disabled="agent.disabled"
              >
                <span>{{ agent.label }}</span>
              </el-radio-button>
            </el-radio-group>
          </div>
          <div class="sidebar-header">
            <el-button
              type="primary"
              class="sidebar-new-btn"
              :loading="starting"
              :disabled="!currentPath || selectableAgentOptions.length === 0"
              @click="newConversation(); sidebarVisible = false;"
            >
              <el-icon><plus /></el-icon>
              <span>新对话</span>
            </el-button>
            <div class="sidebar-search-row">
              <el-input
                v-model="historySearch"
                size="small"
                clearable
                placeholder="搜索历史对话..."
              >
                <template #prefix>
                  <el-icon><search /></el-icon>
                </template>
              </el-input>
              <el-button size="small" text :loading="historyLoading" aria-label="刷新列表" @click="loadHistory(true)">
                <el-icon><refresh /></el-icon>
              </el-button>
            </div>
          </div>
          <div class="history-list" @scroll="onHistoryScroll">
            <div v-for="group in filteredGroupedHistory" :key="group.label">
              <div class="history-group-title">
                <span>{{ group.label }}</span>
              </div>
              <div
                v-for="h in group.items"
                :key="h.sessionId"
                :class="['history-item', { 'is-active': h.sessionId === activeSessionId }]"
                @click="resumeHistory(h); sidebarVisible = false;"
              >
                <div class="history-item-body">
                  <div class="history-title">
                    <span class="history-title-text" :title="h.title || '新对话'">{{ h.title || '新对话' }}</span>
                    <el-tag v-if="h.running" class="history-running-tag" size="small" type="warning" effect="plain">运行中</el-tag>
                  </div>
                  <div class="history-meta">
                    <span v-if="h.agentType" :class="'agent-tag agent-tag-' + h.agentType.toLowerCase()">{{ historyAgentLabel(h) }}</span>
                    <span
                      class="history-meta-text"
                      :title="`${(h.workingDir || '').split('/').pop()} · ${h.messageCount} 条 · ${formatTime(h.createdAt)}`"
                    >
                      {{ (h.workingDir || '').split('/').pop() }} · {{ h.messageCount }} 条 · {{ formatTime(h.createdAt) }}
                    </span>
                  </div>
                  <div v-if="h.modeDisplayName" class="history-mode-row">
                    <span class="history-mode-tag" :title="h.modeDisplayName">{{ h.modeDisplayName }}</span>
                  </div>
                </div>
                <div class="history-item-actions">
                  <el-button size="small" text title="抽屉预览" @click.stop="viewHistory(h.sessionId); sidebarVisible = false;">
                    <el-icon><component :is="'View'" /></el-icon>
                  </el-button>
                  <el-button size="small" text type="primary" title="继续对话" @click.stop="resumeHistory(h); sidebarVisible = false;">
                    <el-icon><video-play /></el-icon>
                  </el-button>
                  <el-button v-if="canDelete(h)" size="small" text type="danger" title="删除会话" @click.stop="deleteHistory(h.sessionId)">
                    <el-icon><delete /></el-icon>
                  </el-button>
                </div>
              </div>
            </div>
            <div v-if="historyLoading" class="history-footer-hint">加载中...</div>
            <div v-else-if="!historyHasMore && historyList.length > 0 && !historySearch.trim()" class="history-footer-hint">没有更多了</div>
            <div v-if="historySearch.trim() && filteredGroupedHistory.length === 0 && !historyLoading" class="history-search-empty">
              <span>未找到匹配的对话</span>
              <el-button size="small" text type="primary" @click="historySearch = ''">清除筛选</el-button>
            </div>
            <el-empty v-else-if="historyList.length === 0 && !historyLoading" description="暂无历史记录" :image-size="48"></el-empty>
          </div>
        </div>
      </el-drawer>

      <!-- ========== 主内容区 ========== -->
      <el-main style="padding: 0; display: flex; flex-direction: column; min-width: 0;">
        <el-alert
          v-if="activeSessionId && !activeRuntimeAvailable"
          type="warning"
          :closable="false"
          show-icon
          style="border-radius: 0; border-left: 0; border-right: 0;"
          title="此会话的 Agent 当前不可用。你仍可查看、分享和评价历史记录。"
        />
        <chat-panel
          style="flex: 1; min-height: 0;"
          :working-dir="currentPath"
          :agent-type="agentType"
          :environment="effectiveEnvironment"
          :runtime-available="activeRuntimeAvailable"
          :initial-session-id="activeSessionId"
          :initial-resume-id="activeResumeId"
          :rag-enabled="chatRagEnabled"
          :mode-id="effectiveModeId"
          :session-title="activeSessionTitle"
          :agent-label="activeAgentDisplayLabel"
          :current-branch="currentBranch"
          @session-created="onSessionCreated"
          @refresh-history="onRefreshHistory"
          @workflow-created="loadWorkflowsBadge"
        ></chat-panel>
      </el-main>
    </el-container>

    <!-- ========== 工作空间弹窗 ========== -->
    <el-dialog
v-model="workspaceDialogVisible" title="工作空间" :width="previewVisible ? (isMobile ? '92%' : '80%') : (isMobile ? '92%' : '520px')"
               data-test="workspace-dialog">
      <el-form label-position="top" size="default">
        <el-form-item label="根路径">
          <el-select v-model="selectedRoot" placeholder="选择根路径" style="width: 100%;" @change="handleRootChange">
            <el-option v-for="root in roots" :key="root" :label="root" :value="root"></el-option>
          </el-select>
        </el-form-item>
        <el-form-item label="当前路径">
          <el-input v-model="workspaceCandidatePath" readonly data-test="workspace-candidate-path">
            <template #prefix>
              <el-icon><folder-opened /></el-icon>
            </template>
          </el-input>
        </el-form-item>
      </el-form>

      <!-- 文件/目录列表 -->
      <div v-if="!previewVisible" class="fs-list-panel">
        <el-scrollbar height="280px">
          <div
            v-for="item in folderList"
            :key="item.path"
            class="fs-item"
            data-test="fs-row"
            :data-name="item.name || item.path"
            @click="item.dir ? loadList(item.path) : null"
          >
            <el-icon v-if="item.dir" style="color: var(--aw-warning);"><folder /></el-icon>
            <el-icon v-else style="color: var(--aw-text-tertiary);"><document /></el-icon>
            <span class="fs-name">{{ item.name || item.path }}</span>
            <span v-if="!item.dir" class="fs-size">{{ formatSize(item.size) }}</span>
            <span v-if="!item.dir && item.name !== '..'" class="fs-actions">
              <el-dropdown trigger="click" @command="handleFileCommand($event, item)" @click.stop>
                <el-icon style="cursor: pointer; font-size: 16px; color: var(--aw-text-tertiary);" @click.stop><more-filled /></el-icon>
                <template #dropdown>
                  <el-dropdown-menu>
                    <el-dropdown-item v-if="isMarkdown(item.name)" command="preview">预览</el-dropdown-item>
                    <el-dropdown-item command="download">下载</el-dropdown-item>
                    <el-dropdown-item command="delete" style="color: var(--aw-danger);">删除</el-dropdown-item>
                  </el-dropdown-menu>
                </template>
              </el-dropdown>
            </span>
          </div>
          <el-empty v-if="folderList.length === 0" description="空目录" :image-size="60"></el-empty>
        </el-scrollbar>
      </div>

      <!-- md 文件预览视图 -->
      <div v-if="previewVisible" data-test="md-preview">
        <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 8px; gap: 8px;">
          <span style="font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;">{{ previewTitle }}</span>
          <el-button size="small" @click="closePreview">返回</el-button>
        </div>
        <el-scrollbar height="380px">
          <div
            v-loading="previewLoading"
            class="md-preview-body md-body"
            @click="handleMarkdownAction"
            @keydown="handleMarkdownAction"
            v-html="previewHtml"
          ></div>
        </el-scrollbar>
      </div>

      <!-- 上传按钮 -->
      <div v-if="!previewVisible" style="margin-top: 12px;">
        <el-upload
          data-test="fs-upload"
          :action="'/api/fs/upload?path=' + encodeURIComponent(workspaceCandidatePath)"
          name="file"
          :show-file-list="false"
          :on-success="onUploadSuccess"
          :on-error="onUploadError"
          multiple>
          <el-button type="primary" size="small" style="width: 100%;">
            <el-icon><upload /></el-icon>
            <span>上传文件</span>
          </el-button>
        </el-upload>
      </div>

      <template #footer>
        <el-button @click="workspaceDialogVisible = false">取消</el-button>
        <el-button type="primary" data-test="workspace-confirm" @click="confirmWorkspace">确认</el-button>
      </template>
    </el-dialog>

    <!-- ========== 定时任务管理弹窗 ========== -->
    <el-dialog v-model="taskManagerVisible" title="定时任务管理" :width="isMobile ? '92%' : '600px'">
      <div style="display: flex; justify-content: flex-end; margin-bottom: 12px;">
        <el-button size="small" @click="loadTasks">
          <el-icon><refresh /></el-icon>
          <span>刷新</span>
        </el-button>
        <el-button size="small" type="primary" style="margin-left: 8px;" @click="openTaskDialog(null)">
          <el-icon><plus /></el-icon>
          <span>新建</span>
        </el-button>
      </div>
      <el-scrollbar max-height="400px">
        <div v-for="t in taskList" :key="t.id" class="task-row" style="border-bottom: 1px solid var(--aw-border-subtle);">
          <div class="task-row-inner">
            <div style="flex: 1; min-width: 0;">
              <div class="task-row-name">
                <span>{{ t.name }}</span>
                <el-tag size="small" :type="t.agentType === 'ANTIGRAVITY' ? 'success' : 'warning'">{{ t.agentType || 'CODEX' }}</el-tag>
                <el-tag size="small" :type="t.enabled ? 'success' : 'info'">{{ t.enabled ? '启用' : '停用' }}</el-tag>
              </div>
              <div class="task-row-meta">
                {{ t.cronExpr }}
                <span v-if="t.lastRunAt"> · 上次: {{ formatTime(t.lastRunAt) }}</span>
              </div>
            </div>
            <div class="task-row-actions">
              <el-tooltip content="立即执行">
                <el-button size="small" text type="success" @click="runTask(t.id)">
                  <el-icon><video-play /></el-icon>
                </el-button>
              </el-tooltip>
              <el-tooltip :content="t.enabled ? '停用' : '启用'">
                <el-button size="small" text :type="t.enabled ? 'warning' : 'primary'" @click="toggleTask(t.id)">
                  <el-icon><component :is="t.enabled ? 'video-pause' : 'caret-right'" /></el-icon>
                </el-button>
              </el-tooltip>
              <el-tooltip content="编辑">
                <el-button size="small" text @click="openTaskDialog(t)">
                  <el-icon><edit /></el-icon>
                </el-button>
              </el-tooltip>
              <el-tooltip content="删除">
                <el-button size="small" text type="danger" @click="deleteTask(t.id)">
                  <el-icon><delete /></el-icon>
                </el-button>
              </el-tooltip>
            </div>
          </div>
        </div>
        <el-empty v-if="taskList.length === 0" description="暂无定时任务" :image-size="40"></el-empty>
      </el-scrollbar>
    </el-dialog>

    <!-- 定时任务编辑对话框 -->
    <el-dialog v-model="taskDialogVisible" :title="taskEditing ? '编辑定时任务' : '新建定时任务'" :width="isMobile ? '92%' : '500px'">
      <el-form label-position="top" size="default">
        <el-form-item label="任务名称">
          <el-input v-model="taskForm.name" placeholder="例如：日报生成"></el-input>
        </el-form-item>
        <el-form-item label="Cron 表达式">
          <el-input v-model="taskForm.cronExpr" placeholder="例如：0 0 9 * * ?">
            <template #append>
              <el-dropdown trigger="click" @command="setCronPreset">
                <el-button>预设</el-button>
                <template #dropdown>
                  <el-dropdown-menu>
                    <el-dropdown-item command="0 */30 * * * ?">每30分钟</el-dropdown-item>
                    <el-dropdown-item command="0 0 * * * ?">每小时</el-dropdown-item>
                    <el-dropdown-item command="0 0 9 * * ?">每天9点</el-dropdown-item>
                    <el-dropdown-item command="0 0 9 * * MON-FRI">工作日9点</el-dropdown-item>
                    <el-dropdown-item command="0 0 */6 * * ?">每6小时</el-dropdown-item>
                  </el-dropdown-menu>
                </template>
              </el-dropdown>
            </template>
          </el-input>
        </el-form-item>
        <el-form-item label="Prompt">
          <el-input v-model="taskForm.prompt" type="textarea" :rows="4" placeholder="要执行的提示词"></el-input>
        </el-form-item>
        <el-form-item label="工作目录">
          <el-input v-model="taskForm.workingDir" placeholder="工作目录路径"></el-input>
        </el-form-item>
        <el-form-item label="执行 Agent">
          <el-radio-group v-model="taskForm.agentType" size="small" data-test="task-agent-select">
            <el-radio-button
              v-for="agent in scheduledTaskAgentOptions"
              :key="agent.type"
              :value="agent.type">
              {{ agent.displayName }}
            </el-radio-button>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="taskDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="taskLoading" @click="saveTask">保存</el-button>
      </template>
    </el-dialog>

    <!-- 历史消息详情弹窗 -->
    <el-drawer v-model="historyDrawerVisible" title="对话详情" :size="isMobile ? '100%' : '50%'" direction="rtl">
      <template #header>
        <div style="display: flex; align-items: center; justify-content: space-between; width: 100%; padding-right: 12px;">
          <span style="font-size: 15px; font-weight: 600; color: var(--aw-text-primary);">对话详情</span>
          <div style="display: flex; gap: 8px;">
            <el-button size="small" type="primary" plain @click="resumeCurrentDrawerHistory">
              <el-icon style="margin-right: 4px;"><video-play /></el-icon>
              继续此对话
            </el-button>
            <el-button size="small" @click="shareSession">
              <el-icon style="margin-right: 4px;"><share /></el-icon>
              分享
            </el-button>
          </div>
        </div>
      </template>
      <div v-for="(msg, i) in historyMessages" :key="i" class="history-msg">
        <div
          class="history-msg-role"
          :class="msg.role === 'user' ? 'is-user' : msg.role === 'system' ? 'is-system' : 'is-assistant'"
        >
          <span>{{ msg.role === 'user' ? '用户' : msg.role === 'system' ? '系统' : '助手' }}</span>
          <span class="history-msg-time">{{ formatTime(msg.timestamp) }}</span>
        </div>
        <!-- /recall 召回卡片 -->
        <div v-if="msg.recall" class="recall-card">
          <div class="recall-card-head" @click="msg.recallOpen = !msg.recallOpen">
            <span class="recall-card-toggle" :class="{ expanded: msg.recallOpen }">
              <el-icon><arrow-right /></el-icon>
            </span>
            <el-icon class="recall-card-icon"><search /></el-icon>
            <span class="recall-card-title">召回了 {{ msg.recall.hits.length }} 条历史参考</span>
            <span v-if="msg.recall.query" class="recall-card-query">“{{ msg.recall.query }}”</span>
          </div>
          <div v-show="msg.recallOpen" class="recall-card-body">
            <div v-for="(h, hi) in msg.recall.hits" :key="hi" class="recall-hit">
              <div class="recall-hit-title">{{ hi + 1 }}. {{ h.title }}</div>
              <div v-if="h.conclusion" class="recall-hit-conclusion">{{ h.conclusion }}</div>
            </div>
            <div v-if="!msg.recall.hits.length" class="recall-empty">无匹配历史，已照常发送原消息</div>
          </div>
        </div>
        <!-- user message -->
        <div v-if="msg.role === 'user'" class="history-msg-content">
          <div v-if="msg.bodyText" class="history-msg-text">{{ msg.bodyText }}</div>
          <div v-if="msg.images && msg.images.length" class="message-image-grid">
            <el-image
              v-for="(img, ii) in msg.images"
              :key="ii"
              :src="imageUrl(img)"
              :preview-src-list="msg.images.map(imageUrl)"
              :initial-index="ii"
              fit="cover"
              hide-on-click-modal
              preview-teleported
              class="history-image"
            >
              <template #error>
                <div class="history-image-broken">图片不可用</div>
              </template>
            </el-image>
          </div>
        </div>
        <!-- assistant with parsed segments -->
        <div v-else-if="msg.parsedSegments" class="history-msg-content">
          <template v-for="(seg, si) in msg.parsedSegments" :key="si">
            <div v-if="seg.type === 'text' || seg.type === 'result'" class="text-segment-wrap">
              <button class="copy-btn" type="button" title="复制 Markdown" @click="copySegment(seg.content)">
                <el-icon><copy-document /></el-icon>
                <span>复制</span>
              </button>
              <div
                class="text-segment md-body"
                @click="handleMarkdownAction"
                @keydown="handleMarkdownAction"
                v-html="renderMarkdown(seg.content)"
              ></div>
            </div>
            <div v-else-if="seg.type === 'tool'" class="tool-block">
              <div class="tool-header" @click="seg._expanded = !seg._expanded">
                <span class="tool-toggle" :class="{ expanded: seg._expanded }">
                  <el-icon><arrow-right /></el-icon>
                </span>
                <span class="tool-label">{{ seg.name }}</span>
              </div>
              <div v-show="seg._expanded" class="tool-content">{{ seg.content }}</div>
            </div>
            <div v-else-if="seg.type === 'tool_result'" class="tool-block">
              <div class="tool-header" @click="seg._expanded = !seg._expanded">
                <span class="tool-toggle" :class="{ expanded: seg._expanded }">
                  <el-icon><arrow-right /></el-icon>
                </span>
                <span class="tool-label">Tool Result</span>
              </div>
              <div v-show="seg._expanded" class="tool-content">{{ seg.content }}</div>
            </div>
          </template>
        </div>
        <!-- fallback for assistant without parsed segments -->
        <div
          v-else
          class="history-msg-content md-body"
          @click="handleMarkdownAction"
          @keydown="handleMarkdownAction"
          v-html="renderMarkdown(msg.content)"
        ></div>
      </div>
      <el-empty v-if="historyMessages.length === 0" description="暂无消息" :image-size="60"></el-empty>
    </el-drawer>
  </el-container>
</template>

<script>
import {
  formatSize,
  renderMarkdown,
  imageUrl,
  formatTime,
  escapeHtml,
  IMAGE_PATH_RE
} from './lib/formatters.js';
import { copySegment } from './lib/clipboard.js';
import { handleMarkdownAction } from './lib/markdown-actions.js';
import { shareSession } from './lib/share-session.js';
import { useTheme } from './composables/useTheme.js';
import {
  agentLabel,
  isAgentUsable,
  isCliAgent,
  resolveNewConversationAgent,
  selectableAgents,
  shouldApplyCatalogDefault,
  supportsModeSwitch,
} from './lib/agent-catalog.js';
import { ref, computed, onMounted, watch } from 'vue';
import { ElMessage } from 'element-plus';
import { useAuth } from './composables/useAuth.js';
import { useFileSystem } from './composables/useFileSystem.js';
import { useWorktree } from './composables/useWorktree.js';
import { useHistory } from './composables/useHistory.js';
import { useScheduledTask } from './composables/useScheduledTask.js';
import ModeSwitcher from './components/ModeSwitcher.vue';
import {
  listMyModes, forkMode, switchSessionMode,
} from './api/mode.js';
import { probeWorkflowInboxBadge } from './api/workflow.js';
import {
  buildModeOptionGroups, modeLabel, newIdempotencyKey,
  isTemplateOption, templateDefinitionIdentifier, templateRevisionId,
} from './lib/mode-switch.js';

export default {
  components: { ModeSwitcher },
  setup() {
    // auth + file-system 从 composable 引入(FE-R3.2 拆出,原内联状态/方法删除)
    const {
      authEnabled, username, currentUserId, canUseScheduledTask, isAdmin, initAuth, doLogout
    } = useAuth();
    const { isDark, toggleTheme } = useTheme();
    const goToAdmin = () => { window.location.href = '/admin/dashboard.html'; };
    const goToWorkflows = () => { window.location.href = '/workflows.html'; };
    const goToGitSettings = () => { window.location.href = '/git-settings.html'; };
    const userInitial = computed(() => {
      const name = (username.value || 'U').trim();
      return name ? name.charAt(0).toUpperCase() : 'U';
    });
    const onUserMenuCommand = (command) => {
      if (command === 'git-settings') goToGitSettings();
      else if (command === 'admin') goToAdmin();
      else if (command === 'theme') toggleTheme();
    };
    const {
      roots, selectedRoot, workspaceCandidatePath, currentPath, folderList,
      workspaceDialogVisible, previewVisible, previewTitle, previewHtml, previewLoading,
      loadList, handleRootChange, openWorkspaceDialog, confirmWorkspace,
      handleFileCommand, closePreview, isMarkdown, onUploadSuccess, onUploadError,
      initFileSystem, setDefaultRoot
    } = useFileSystem();
    // worktree 从 composable 引入(FE-R3.3 拆出,原内联状态/方法删除)
    const {
      selectedBranch, currentBranch, switchingBranch, savedBranches, switchResult,
      removingBranch, originalWorkspacePath, updatingBranch, updateResult,
      worktreeBranches, branchPopoverVisible, branchOptions,
      saveWorktreeState, clearWorktreeState, loadWorktreeBranches,
      switchBranch, updateBranch, clearBranch, removeSavedBranch,
      restoreWorktreeState
    } = useWorktree({ selectedRoot, currentPath, loadList });
    // Agent 身份、展示名、运行时可用性和默认版本全部由后端 Catalog 提供。
    // localStorage 只保存新对话偏好；已绑定会话始终以服务端 session.agentType/env 为准。
    const readPreferredAgentType = () => {
      const stored = localStorage.getItem('agent_type');
      return stored || 'CODEX';
    };
    const agentType = ref(readPreferredAgentType());
    // 当前 ChatPanel 的会话标识:由组件 session-created 回填 / 宿主点历史时设置,
    // 驱动顶栏 Agent 选择器锁定,并作为 initialSessionId/initialResumeId 传给组件触发 resume。
    const activeSessionId = ref('');
    const activeResumeId = ref('');
    const activeEnvironment = ref('');
    const agentCatalog = ref(null);
    const environments = ref([]);
    const selectedEnvironment = ref(localStorage.getItem('agent_env') || '');
    const effectiveEnvironment = computed(() =>
      activeSessionId.value ? activeEnvironment.value : selectedEnvironment.value);
    const selectableAgentOptions = computed(() =>
      selectableAgents(agentCatalog.value, effectiveEnvironment.value));
    const activeRuntimeAvailable = computed(() =>
      !activeSessionId.value || isAgentUsable(
        agentCatalog.value, agentType.value, effectiveEnvironment.value));
    const displayedAgentOptions = computed(() => {
      const options = selectableAgentOptions.value.map((offer) => ({
        type: offer.type,
        label: offer.displayName,
        disabled: false,
      }));
      if (activeSessionId.value && !options.some((option) => option.type === agentType.value)) {
        options.push({
          type: agentType.value,
          label: agentLabel(agentCatalog.value, agentType.value,
            effectiveEnvironment.value, true),
          disabled: true,
        });
      }
      return options;
    });
    const starting = ref(false);
    // ========== 模式切换状态(须先于 useHistory 声明:恢复历史会话需回填 effectiveModeId) ==========
    // 顶栏 ModeSwitcher 数据源:平铺单组(默认 + 我的 + 未 fork 内置模板),loadModes 拉取。
    const myModes = ref([]);
    const modeTemplates = ref([]);
    const modeSwitching = ref(false);
    // 当前生效模式 id('' = 默认模式):新建态作为创建会话入参;会话内切换由后端
    // fork 新会话,回填 activeSessionId 后更新此值;恢复历史会话时由 resumeHistory 回填。
    const effectiveModeId = ref('');
    // 历史 + 定时任务 从 composable 引入(FE-R3.4 拆出,原内联状态/方法删除)
    const {
      historyList, historyPage, historyHasMore, historyLoading,
      historyMessages, historyDrawerVisible, currentHistorySessionId,
      groupedHistory, loadHistory, onHistoryScroll, canDelete,
      deleteHistory, viewHistory, resumeHistory, shareSessionFor
    } = useHistory({
      currentUserId, agentType, activeResumeId, activeSessionId, activeEnvironment,
      effectiveModeId,
    });
    const scheduledTaskAgentOptions = computed(() => {
      const cliOffers = selectableAgentOptions.value.filter((offer) => isCliAgent(offer.type));
      return cliOffers.length > 0 ? cliOffers : [{ type: 'CODEX', displayName: 'Codex' }];
    });
    const {
      taskList, taskDialogVisible, taskEditing, taskForm, taskLoading, taskManagerVisible,
      loadTasks, openTaskDialog, saveTask, deleteTask, toggleTask, runTask, setCronPreset
    } = useScheduledTask({ currentPath, defaultAgentType: agentType });

    // --- chat-rag 召回开关探测 (召回历史浏览已迁至管理后台 /admin/refinery.html) ---
    const chatRagEnabled = ref(false);
    // --- 并行任务收件箱探测（503/404 静默降级隐藏入口） ---
    const workflowsAvailable = ref(false);
    const workflowsBadgeCount = ref(0);
    const loadWorkflowsBadge = async () => {
      const result = await probeWorkflowInboxBadge();
      workflowsAvailable.value = result.available;
      workflowsBadgeCount.value = result.count;
    };

    const sidebarVisible = ref(false);
    const sidebarCollapsed = ref(localStorage.getItem('agentweb.sidebarCollapsed') === 'true');
    const toggleSidebar = () => {
      sidebarCollapsed.value = !sidebarCollapsed.value;
      try { localStorage.setItem('agentweb.sidebarCollapsed', String(sidebarCollapsed.value)); } catch (e) { /* ignore */ }
    };
    const historySearch = ref('');
    const filteredGroupedHistory = computed(() => {
      const q = historySearch.value.trim().toLowerCase();
      if (!q) return groupedHistory.value;
      return groupedHistory.value
        .map((group) => ({
          label: group.label,
          items: group.items.filter((h) => {
            const title = (h.title || '新对话').toLowerCase();
            const dir = (h.workingDir || '').toLowerCase();
            const agent = (h.agentType || '').toLowerCase();
            return title.includes(q) || dir.includes(q) || agent.includes(q);
          }),
        }))
        .filter((group) => group.items.length > 0);
    });
    const activeSessionTitle = computed(() => {
      if (!activeSessionId.value) return '';
      const matched = historyList.value.find((h) => h.sessionId === activeSessionId.value);
      return (matched && matched.title) || '';
    });
    const activeAgentDisplayLabel = computed(() => {
      if (!agentType.value) return '';
      return agentLabel(agentCatalog.value, agentType.value, effectiveEnvironment.value, false);
    });
    const resumeCurrentDrawerHistory = () => {
      const sid = currentHistorySessionId.value;
      const found = historyList.value.find((h) => h.sessionId === sid);
      if (found) {
        resumeHistory(found);
        historyDrawerVisible.value = false;
      }
    };
    const isMobile = ref(window.innerWidth <= 768);

    window.addEventListener('resize', () => {
      isMobile.value = window.innerWidth <= 768;
      if (!isMobile.value) sidebarVisible.value = false;
    });

    // ========== 初始化 ==========
    const init = async () => {
      // auth: useAuth.initAuth(未登录跳转,返回 false 时 init 终止)
      const authed = await initAuth();
      if (!authed) return;
      // 探测 chat-rag 是否启用: enabled=false 时 controller 不装配, /chunks 返回 404 -> 隐藏入口
      try {
        const probe = await fetch('/api/refinery/chunks?page=1&size=1');
        chatRagEnabled.value = probe.ok;
      } catch (e) {
        // 忽略，保留 false
      }
      // 先加载环境和 Agent Catalog。第一个声明环境是新会话的兼容默认值，界面不另行
      // 暴露环境切换；NATIVE 会因此精确携带其 bound environment 创建会话。
      try {
        const [envResponse, catalogResponse] = await Promise.all([
          fetch('/api/chat/envs'),
          fetch('/api/chat/agents'),
        ]);
        if (!envResponse.ok || !catalogResponse.ok) throw new Error('catalog unavailable');
        environments.value = await envResponse.json();
        agentCatalog.value = await catalogResponse.json();
        const knownEnvironment = environments.value.some(
          (environment) => environment.key === selectedEnvironment.value);
        if (!knownEnvironment) {
          selectedEnvironment.value = environments.value[0]?.key || '';
          if (selectedEnvironment.value) {
            localStorage.setItem('agent_env', selectedEnvironment.value);
          }
        }
        if (agentCatalog.value && agentCatalog.value.defaultAgent) {
          const appliedVer = localStorage.getItem('agent_type_force_version');
          if (shouldApplyCatalogDefault(appliedVer,
            agentCatalog.value.defaultVersion, activeSessionId.value)) {
            localStorage.setItem('agent_type', agentCatalog.value.defaultAgent);
            localStorage.setItem('agent_type_force_version',
              String(agentCatalog.value.defaultVersion));
            agentType.value = resolveNewConversationAgent(agentCatalog.value,
              agentCatalog.value.defaultAgent, selectedEnvironment.value);
          } else if (!activeSessionId.value) {
            agentType.value = resolveNewConversationAgent(agentCatalog.value,
              readPreferredAgentType(), selectedEnvironment.value);
          }
        }
      } catch (e) {
        ElMessage.warning('Agent 列表加载失败，请刷新页面重试');
      }
      // fs roots(useFileSystem.initFileSystem) + worktree 恢复(useWorktree.restoreWorktreeState)
      const data = await initFileSystem();
      if (data.length > 0) {
        const restored = await restoreWorktreeState(data);
        if (!restored) await setDefaultRoot();
      }
    };

    // ========== 会话管理(宿主侧) ==========
    // 聊天闭环已迁入 ChatPanel 组件;宿主只管「开新对话」:置空 active*,
    // 组件经 initialSessionId='' 自行清空,顶栏 agent 恢复用户偏好。
    const newConversation = async () => {
      activeSessionId.value = '';
      activeResumeId.value = '';
      activeEnvironment.value = '';
      effectiveModeId.value = '';
      if (agentCatalog.value) {
        agentType.value = resolveNewConversationAgent(agentCatalog.value,
          readPreferredAgentType(), selectedEnvironment.value);
      }
      ElMessage.success('新对话已就绪');
    };

    // formatTime / escapeHtml 由 lib/formatters.js 提供,顶部已解构。

    // ========== Agent 类型 ==========
    const onAgentTypeChange = (val) => {
      // 会话开始后下拉是 disabled 的, 这里只处理新建态的切换
      localStorage.setItem('agent_type', val);
      if (!supportsModeSwitch(val)) {
        effectiveModeId.value = '';
      }
      ElMessage.info({
        message: '已切换到 ' + agentLabel(agentCatalog.value, val,
          selectedEnvironment.value, false),
        duration: 2000,
      });
    };

    // ========== 模式切换逻辑 ==========

    const modeGroups = computed(() =>
      buildModeOptionGroups(myModes.value, modeTemplates.value));
    const hasAvailableModes = computed(() =>
      myModes.value.length > 0 || Boolean(effectiveModeId.value));
    const currentModeLabel = computed(() =>
      modeLabel(modeGroups.value, effectiveModeId.value));

    // 拉取我的模式（不再拉取旧版模板库）;接口不可用时降级为隐藏模式切换,不阻塞主流程。
    const loadModes = async () => {
      try {
        myModes.value = await listMyModes();
        modeTemplates.value = [];
      } catch (e) {
        console.warn('load modes failed', e);
      }
    };

    // 切换模式:模板项先 fork 为我的模式;有活跃会话时走单步同步切换,
    // 后端生成新会话与交接文档,宿主回填 active* 触发组件重载。
    const onModeChange = async (value) => {
      if (!activeRuntimeAvailable.value || !supportsModeSwitch(agentType.value)) return;
      if (modeSwitching.value || value === effectiveModeId.value) return;
      modeSwitching.value = true;
      try {
        let targetModeId = value;
        if (isTemplateOption(value)) {
          const forked = await forkMode(
            templateDefinitionIdentifier(value), templateRevisionId(value));
          myModes.value = [...myModes.value, forked];
          targetModeId = forked.id;
        }
        if (activeSessionId.value) {
          const result = await switchSessionMode(
            activeSessionId.value, targetModeId, newIdempotencyKey());
          activeSessionId.value = result.newSessionId;
          activeResumeId.value = '';
        }
        effectiveModeId.value = targetModeId;
        ElMessage.info({
          message: (activeSessionId.value ? '已切换到 ' : '已选择模式：')
            + modeLabel(modeGroups.value, targetModeId),
          duration: 2000,
        });
      } catch (e) {
        ElMessage.error('模式切换失败，请重试');
      } finally {
        modeSwitching.value = false;
      }
    };

    // 模式管理入口:跳转管理后台 /admin/modes.html(仅管理员;全量模式维护 + 能力目录)。
    const onModeManage = () => {
      window.location.href = '/admin/modes.html';
    };

    // ========== ChatPanel 宿主回调 ==========    // 组件新建会话:回填 active* 锁定顶栏 Agent。历史列表在任务提交后统一刷新，
    // 避免创建会话与提交任务之间连续清空/重绘侧栏。
    const onSessionCreated = (payload) => {
      activeSessionId.value = payload.sessionId;
      activeResumeId.value = '';
      activeEnvironment.value = payload.env || selectedEnvironment.value;
      if (payload.agentType) agentType.value = payload.agentType;
    };
    // 组件流结束 / 回退后:重拉历史列表,同步标题与消息数
    const onRefreshHistory = () => {
      loadHistory(true);
      loadWorkflowsBadge();
    };

    // ========== 生命周期 ==========
    onMounted(async () => {
      await init();
      await loadModes();
      await loadHistory(true);
      await loadTasks();
      await loadWorkflowsBadge();
    });


    // 切工作目录:置空 active*,ChatPanel 经 workingDir / initialSession 自行清空并重载命令
    watch(currentPath, () => {
      activeSessionId.value = '';
      activeResumeId.value = '';
      activeEnvironment.value = '';
      effectiveModeId.value = '';
    });

    watch(branchPopoverVisible, (v) => {
      if (v) loadWorktreeBranches();
    });

    const historyAgentLabel = (session) => agentLabel(
      agentCatalog.value,
      session.agentType || '',
      session.env || selectedEnvironment.value,
      true,
    );

    return {
      modeGroups, hasAvailableModes, currentModeLabel, effectiveModeId, modeSwitching,
      onModeChange, onModeManage,
      roots,
      selectedRoot,
      workspaceCandidatePath,
      currentPath,
      folderList,
      previewVisible,
      previewTitle,
      previewHtml,
      previewLoading,
      isMarkdown,
      closePreview,
      agentType,
      activeSessionId,
      activeResumeId,
      activeEnvironment,
      effectiveEnvironment,
      selectableAgentOptions,
      displayedAgentOptions,
      scheduledTaskAgentOptions,
      supportsModeSwitch,
      activeRuntimeAvailable,
      username,
      starting,
      handleRootChange,
      loadList,
      openWorkspaceDialog,
      confirmWorkspace,
      newConversation,
      onAgentTypeChange,
      historyAgentLabel,
      onSessionCreated,
      onRefreshHistory,
      formatSize,
      handleFileCommand,
      selectedBranch,
      currentBranch,
      switchingBranch,
      savedBranches,
      branchOptions,
      branchPopoverVisible,
      switchResult,
      removingBranch,
      switchBranch,
      updateBranch,
      updatingBranch,
      updateResult,
      clearBranch,
      removeSavedBranch,
      onUploadSuccess,
      onUploadError,
      renderMarkdown,
      imageUrl,
      copySegment,
      handleMarkdownAction,
      isDark,
      toggleTheme,
      userInitial,
      onUserMenuCommand,
      sidebarCollapsed,
      toggleSidebar,
      historySearch,
      filteredGroupedHistory,
      activeSessionTitle,
      activeAgentDisplayLabel,
      resumeCurrentDrawerHistory,
      historyList,
      historyLoading,
      historyHasMore,
      historyMessages,
      historyDrawerVisible,
      loadHistory,
      onHistoryScroll,
      deleteHistory,
      canDelete,
      canUseScheduledTask,
      viewHistory,
      resumeHistory,
      shareSession,
      formatTime,
      escapeHtml,
      taskList,
      taskDialogVisible,
      taskEditing,
      taskForm,
      taskLoading,
      loadTasks,
      openTaskDialog,
      saveTask,
      deleteTask,
      toggleTask,
      runTask,
      setCronPreset,
      workspaceDialogVisible,
      taskManagerVisible,
      chatRagEnabled,
      workflowsAvailable,
      workflowsBadgeCount,
      goToWorkflows,
      sidebarVisible,
      isMobile,
      groupedHistory,
      authEnabled,
      isAdmin,
      goToAdmin,
      doLogout,
    };
  }
};
</script>
