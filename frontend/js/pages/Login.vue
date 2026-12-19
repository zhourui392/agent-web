<template>
  <div class="login-root">
    <div class="login-theme-corner">
      <el-tooltip :content="isDark ? '切换为浅色模式' : '切换为深色模式'" placement="left">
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
    </div>

    <div class="login-card">
      <div class="login-brand">
        <span class="aw-brand-mark login-brand-mark" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M12 3l8 4.5v9L12 21l-8-4.5v-9L12 3z" />
            <path d="M12 12l8-4.5M12 12v9M12 12L4 7.5" />
          </svg>
        </span>
        <span class="login-brand-name">Agent Q&amp;A</span>
      </div>

      <h1 class="login-title">登录工作台</h1>
      <p class="login-subtitle">使用用户名和密码登录 · 会话保留 7 天</p>

      <el-form label-position="top" @submit.prevent="onLogin">
        <el-form-item label="用户名">
          <el-input
            v-model="username"
            size="large"
            autocomplete="username"
            placeholder="请输入用户名"
            clearable
          ></el-input>
        </el-form-item>
        <el-form-item label="密码">
          <el-input
            v-model="password"
            size="large"
            type="password"
            autocomplete="current-password"
            placeholder="请输入密码"
            show-password
            @keyup.enter="onLogin"
          ></el-input>
        </el-form-item>
        <el-button
          type="primary"
          size="large"
          :loading="submitting"
          class="login-submit-btn"
          @click="onLogin"
        >
          登录
        </el-button>
      </el-form>

      <div v-if="errorMessage" class="error-tip">{{ errorMessage }}</div>
    </div>

    <div class="login-footer">Agent Web · Engineering Workspace</div>
  </div>
</template>

<script>
/**
 * 登录页组件。极简工程工作台风格，支持深浅主题切换。
 *
 * @author zhourui(V33215020)
 */
import { ref, onMounted } from 'vue';
import { sanitizeRedirect } from '../lib/redirect.js';
import { useTheme } from '../composables/useTheme.js';

export default {
  setup() {
    const { isDark, toggleTheme } = useTheme();
    const username = ref('');
    const password = ref('');
    const submitting = ref(false);
    const errorMessage = ref('');

    function getRedirect() {
      const params = new URLSearchParams(window.location.search);
      return sanitizeRedirect(params.get('redirect'));
    }

    // 只记住用户名，密码永不写入浏览器存储。
    const LOGIN_MEMORY_KEY = 'agentweb.loginUsername';
    function saveLoginMemory() {
      try {
        localStorage.setItem(LOGIN_MEMORY_KEY, username.value.trim());
      } catch (e) { /* 隐私模式 / 禁用 localStorage 时静默 */ }
    }
    function restoreLoginMemory() {
      try {
        username.value = localStorage.getItem(LOGIN_MEMORY_KEY) || '';
      } catch (e) { /* 读取失败按空表单处理 */ }
    }

    async function onLogin() {
      if (!username.value.trim() || !password.value) {
        errorMessage.value = '用户名与密码都不能为空';
        return;
      }
      submitting.value = true;
      errorMessage.value = '';
      try {
        const resp = await fetch('/api/auth/login', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({
            username: username.value.trim(),
            password: password.value,
          }),
        });
        if (!resp.ok) {
          errorMessage.value = resp.status === 401 ? '用户名或密码错误' : '登录失败，请稍后重试';
          return;
        }
        saveLoginMemory();
        password.value = '';
        window.location.href = getRedirect();
      } catch (e) {
        errorMessage.value = '网络错误: ' + e.message;
      } finally {
        submitting.value = false;
      }
    }

    onMounted(() => {
      restoreLoginMemory();
    });

    return { isDark, toggleTheme, username, password, submitting, errorMessage, onLogin };
  },
};
</script>

<style>
html,
body,
#app {
  margin: 0;
  padding: 0;
  height: 100%;
}
.login-root {
  position: relative;
  min-height: 100%;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 24px 16px;
  background-color: var(--aw-bg-canvas);
  background-image: radial-gradient(var(--aw-dot-color) 1px, transparent 1px);
  background-size: 22px 22px;
  font-family: var(--aw-font-sans);
}
.login-theme-corner {
  position: fixed;
  top: 16px;
  right: 16px;
}
.login-card {
  width: 100%;
  max-width: 396px;
  background: var(--aw-bg-surface);
  border: 1px solid var(--aw-border);
  border-radius: var(--aw-radius-lg);
  box-shadow: var(--aw-shadow-md);
  padding: 32px 30px 28px;
}
.login-brand {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 22px;
}
.login-brand-mark {
  width: 30px;
  height: 30px;
  border-radius: 9px;
}
.login-brand-name {
  font-size: 14.5px;
  font-weight: 700;
  letter-spacing: -0.02em;
  color: var(--aw-text-primary);
}
.login-title {
  font-size: 22px;
  font-weight: 700;
  letter-spacing: -0.025em;
  color: var(--aw-text-primary);
  margin: 0 0 6px;
}
.login-subtitle {
  font-size: 13px;
  color: var(--aw-text-tertiary);
  margin: 0 0 24px;
}
.login-submit-btn {
  width: 100%;
  margin-top: 6px;
  font-weight: 600;
}
.error-tip {
  margin-top: 14px;
  padding: 9px 12px;
  border-radius: var(--aw-radius-sm);
  background: var(--aw-danger-soft);
  border: 1px solid var(--aw-danger-border);
  color: var(--aw-danger);
  font-size: 12.5px;
  line-height: 1.5;
}
.login-footer {
  margin-top: 20px;
  font-size: 11.5px;
  color: var(--aw-text-muted);
  letter-spacing: 0.02em;
}
</style>
