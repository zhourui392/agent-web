<template>
  <div>
    <div v-if="!authed" class="login-wrap">
      <el-card v-loading="checking" class="login-card" shadow="never">
        <div class="admin-login-brand">
          <span class="aw-brand-mark" aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <path d="M12 3l8 4.5v9L12 21l-8-4.5v-9L12 3z" />
              <path d="M12 12l8-4.5M12 12v9M12 12L4 7.5" />
            </svg>
          </span>
          <h1 class="admin-login-title">Agent Q&amp;A · 管理后台</h1>
        </div>
        <p class="admin-login-desc">请使用具有 ADMIN 角色的账户登录后访问平台配置与观测视图。</p>
        <div v-if="loginError" class="admin-login-error">{{ loginError }}</div>
        <el-button type="primary" size="large" style="width: 100%;" @click="login">前往登录</el-button>
      </el-card>
    </div>

    <template v-else>
      <div class="admin-header">
        <div class="admin-header-brand">
          <span class="aw-brand-mark" aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <path d="M12 3l8 4.5v9L12 21l-8-4.5v-9L12 3z" />
              <path d="M12 12l8-4.5M12 12v9M12 12L4 7.5" />
            </svg>
          </span>
          <span class="title">Agent Q&amp;A</span>
          <span class="admin-badge">Admin</span>
        </div>
        <span class="spacer"></span>
        <slot name="header-actions"></slot>
        <div class="admin-header-divider"></div>
        <a href="/index.html" class="admin-back-link">
          <el-icon><arrow-left /></el-icon>
          <span>返回控制台</span>
        </a>
        <el-tooltip :content="isDark ? '切换为浅色模式' : '切换为深色模式'" placement="bottom">
          <button
            type="button"
            class="theme-toggle-btn"
            :aria-label="isDark ? '切换为浅色模式' : '切换为深色模式'"
            @click="toggleTheme"
          >
            <el-icon size="16">
              <sunny v-if="isDark" />
              <moon v-else />
            </el-icon>
          </button>
        </el-tooltip>
        <el-button text type="danger" @click="logout">退出</el-button>
      </div>

      <el-container class="admin-layout">
        <el-aside width="228px" class="admin-aside">
          <el-menu :default-active="active" @select="onMenuSelect">
            <div class="admin-nav-group-label">概览与对话</div>
            <el-menu-item index="dashboard">
              <el-icon><data-board /></el-icon>
              <span>大盘</span>
            </el-menu-item>
            <el-menu-item index="conversations">
              <el-icon><chat-dot-round /></el-icon>
              <span>对话记录</span>
            </el-menu-item>

            <div class="admin-nav-group-label">能力与编排</div>
            <el-menu-item index="lane-services">
              <el-icon><operation /></el-icon>
              <span>Lane 服务</span>
            </el-menu-item>
            <el-menu-item index="sub-agents">
              <el-icon><cpu /></el-icon>
              <span>子 Agent</span>
            </el-menu-item>
            <el-menu-item index="capabilities">
              <el-icon><collection /></el-icon>
              <span>能力配置</span>
            </el-menu-item>
            <el-menu-item index="modes">
              <el-icon><magic-stick /></el-icon>
              <span>对话模式</span>
            </el-menu-item>

            <div class="admin-nav-group-label">可观测与知识</div>
            <el-menu-item index="orchestration-metrics">
              <el-icon><trend-charts /></el-icon>
              <span>编排观测</span>
            </el-menu-item>
            <el-menu-item index="tool-invocation-analytics">
              <el-icon><histogram /></el-icon>
              <span>工具分析</span>
            </el-menu-item>
            <el-menu-item v-if="ragEnabled" index="recall">
              <el-icon><search /></el-icon>
              <span>召回观测</span>
            </el-menu-item>
            <el-menu-item v-if="ragEnabled" index="refinery">
              <el-icon><files /></el-icon>
              <span>召回历史</span>
            </el-menu-item>

            <div class="admin-nav-group-label">平台管理</div>
            <el-menu-item index="users">
              <el-icon><user /></el-icon>
              <span>用户管理</span>
            </el-menu-item>
            <el-menu-item index="settings">
              <el-icon><setting /></el-icon>
              <span>系统设置</span>
            </el-menu-item>
          </el-menu>
        </el-aside>

        <el-main class="admin-main">
          <slot></slot>
        </el-main>
      </el-container>
    </template>
  </div>
</template>

<script>
/**
 * 管理后台外壳组件 AdminShell (ES module)。
 *
 * 承载 ADMIN 角色门、分组导航侧栏、顶栏动作与深浅主题切换。
 *
 * @author zhourui(V33215020)
 */
import { ref, onMounted } from 'vue';
import { useTheme } from '../composables/useTheme.js';

export default {
  name: 'AdminShell',
  props: {
    active: { type: String, default: 'dashboard' },
  },
  emits: ['ready', 'logout'],
  setup(props, { emit }) {
    const { isDark, toggleTheme } = useTheme();
    const authed = ref(false);
    const checking = ref(true);
    const loginError = ref('');
    const ragEnabled = ref(false);

    function onMenuSelect(index) {
      if (index === props.active) {
        return;
      }
      location.href = '/admin/' + index + '.html';
    }

    async function probeRefinery() {
      try {
        const res = await fetch('/api/refinery/chunks?page=1&size=1');
        ragEnabled.value = res.ok;
      } catch (e) {
        // 静默：探测不到按未启用处理
      }
    }

    async function checkStatus() {
      checking.value = true;
      try {
        const status = await (await fetch('/api/auth/status')).json();
        authed.value = !!status.authenticated && status.role === 'ADMIN';
        if (authed.value) {
          emit('ready');
          probeRefinery();
        } else if (status.authenticated) {
          loginError.value = '当前账户无管理员权限';
        }
      } catch (e) {
        // 状态接口异常按未登录处理
      } finally {
        checking.value = false;
      }
    }

    function login() {
      const redirect = location.pathname + location.search + location.hash;
      location.href = '/login.html?redirect=' + encodeURIComponent(redirect);
    }

    async function logout() {
      try {
        await fetch('/api/auth/logout', { method: 'POST' });
      } catch (e) {
        // 忽略：本地状态照常清空
      }
      authed.value = false;
      location.href = '/login.html';
      emit('logout');
    }

    onMounted(checkStatus);

    return { isDark, toggleTheme, authed, checking, loginError, ragEnabled, onMenuSelect, login, logout };
  },
};
</script>
