<template>
  <div class="git-settings-root">
    <div class="page-header">
      <div class="page-header-brand">
        <span class="aw-brand-mark" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M12 3l8 4.5v9L12 21l-8-4.5v-9L12 3z" />
            <path d="M12 12l8-4.5M12 12v9M12 12L4 7.5" />
          </svg>
        </span>
        <span class="title">Agent Q&amp;A · Git 设置</span>
      </div>
      <span class="spacer"></span>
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
      <el-button text @click="goBack">
        <el-icon><arrow-left /></el-icon>
        <span>返回控制台</span>
      </el-button>
    </div>

    <div v-loading="loading" class="wrap">
      <div class="settings-intro">
        <h1>Git 身份与凭证</h1>
        <p>配置属于当前用户的提交者信息与可选 GitLab 凭证，用于独立 worktree 提交与拉取。</p>
      </div>

      <el-card shadow="never">
        <template #header>
          <div class="card-head-title">每用户 Git 提交身份与凭证</div>
        </template>

        <div class="who">
          <span class="who-avatar">{{ userInitial }}</span>
          <div>
            当前用户：<strong>{{ username || '(未知)' }}</strong>
            <span class="uid">（工号 {{ userId || '-' }}）</span>
          </div>
        </div>

        <el-alert
          v-if="form.readOnly"
          type="info"
          :closable="false"
          show-icon
          title="当前为系统默认用户，使用机器默认 git 配置，不可修改"
          description="IP 直连入口绑定的默认用户继承机器全局 ~/.gitconfig 与机器凭证。"
          style="margin-bottom: 18px;"
        ></el-alert>

        <el-form label-position="top" :disabled="form.readOnly" @submit.prevent>
          <div class="form-grid-two">
            <el-form-item label="提交者姓名">
              <el-input v-model="form.name" placeholder="git config user.name，例如：周锐" maxlength="80"></el-input>
            </el-form-item>
            <el-form-item label="提交者邮箱">
              <el-input v-model="form.email" placeholder="git config user.email，例如：zhourui@example.com" maxlength="120"></el-input>
            </el-form-item>
          </div>

          <el-divider content-position="left">GitLab 凭证（可选）</el-divider>

          <div class="form-grid-two">
            <el-form-item label="GitLab 用户名">
              <el-input v-model="form.credUsername" placeholder="GitLab 用户名" maxlength="120"></el-input>
            </el-form-item>
            <el-form-item label="GitLab 密码">
              <el-input
                v-model="form.credPassword"
                type="password"
                show-password
                :placeholder="credentialConfigured ? '已配置（••••），留空保持不变' : 'GitLab 密码'"
              />
            </el-form-item>
          </div>

          <div class="hint">
            凭证以 AES-256-GCM 加密落库，绝不明文存储 / 回显。修改凭证需同时填写用户名与新密码；留空密码则保留既有凭证。
          </div>

          <div class="form-actions">
            <el-button type="primary" :loading="saving" :disabled="form.readOnly" @click="save">保存</el-button>
          </div>
        </el-form>
      </el-card>
    </div>
  </div>
</template>

<script>
/**
 * Git 设置页组件。统一设计系统与深浅主题。
 *
 * @author zhourui(V33215020)
 */
import { computed, reactive, ref } from 'vue';
import { ElMessage } from 'element-plus';
import { useTheme } from '../composables/useTheme.js';

export default {
  setup() {
    const { isDark, toggleTheme } = useTheme();
    const loading = ref(true);
    const saving = ref(false);
    const userId = ref('');
    const username = ref('');
    const credentialConfigured = ref(false);
    const form = reactive({ name: '', email: '', credUsername: '', credPassword: '', readOnly: false });

    const userInitial = computed(() => {
      const name = (username.value || 'U').trim();
      return name ? name.charAt(0).toUpperCase() : 'U';
    });

    async function loadStatus() {
      try {
        const res = await fetch('/api/auth/status');
        if (res.ok) {
          const s = await res.json();
          userId.value = s.userId || '';
          username.value = s.username || '';
        }
      } catch (e) { /* 状态拿不到不阻断配置读取 */ }
    }

    async function loadConfig() {
      const res = await fetch('/api/user/git-config');
      if (!res.ok) {
        throw new Error('加载配置失败 (' + res.status + ')');
      }
      const c = await res.json();
      form.name = c.name || '';
      form.email = c.email || '';
      form.readOnly = !!c.readOnly;
      credentialConfigured.value = !!c.credentialConfigured;
    }

    async function init() {
      loading.value = true;
      try {
        await loadStatus();
        await loadConfig();
      } catch (e) {
        ElMessage.error(e.message || '加载失败');
      } finally {
        loading.value = false;
      }
    }

    async function save() {
      if (form.readOnly) { return; }
      saving.value = true;
      try {
        const payload = {
          name: form.name,
          email: form.email,
          credUsername: form.credUsername || null,
        };
        if (form.credPassword && form.credPassword.length > 0) {
          payload.credPassword = form.credPassword;
        }
        const res = await fetch('/api/user/git-config', {
          method: 'PUT',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(payload),
        });
        if (res.ok) {
          ElMessage.success('已保存');
          form.credPassword = '';
          await loadConfig();
        } else {
          let msg = '保存失败 (' + res.status + ')';
          try { const b = await res.json(); if (b && b.error) { msg = b.error; } } catch (e) { /* ignore */ }
          ElMessage.error(msg);
        }
      } catch (e) {
        ElMessage.error(e.message || '保存失败');
      } finally {
        saving.value = false;
      }
    }

    function goBack() { window.location.href = 'index.html'; }

    init();
    return {
      isDark,
      toggleTheme,
      loading,
      saving,
      userId,
      username,
      userInitial,
      credentialConfigured,
      form,
      save,
      goBack,
    };
  },
};
</script>

<style>
body {
  margin: 0;
  background: var(--aw-bg-canvas);
  color: var(--aw-text-primary);
  font-family: var(--aw-font-sans);
}
.git-settings-root {
  min-height: 100vh;
  background: var(--aw-bg-canvas);
}
.page-header {
  display: flex;
  align-items: center;
  gap: 10px;
  height: 54px;
  padding: 0 22px;
  background: var(--aw-bg-surface);
  border-bottom: 1px solid var(--aw-border-subtle);
}
.page-header-brand {
  display: inline-flex;
  align-items: center;
  gap: 9px;
}
.page-header .title {
  font-size: 14.5px;
  font-weight: 700;
  letter-spacing: -0.02em;
  color: var(--aw-text-primary);
}
.page-header .spacer {
  flex: 1;
}
.wrap {
  max-width: 720px;
  margin: 32px auto;
  padding: 0 20px 48px;
}
.settings-intro {
  margin-bottom: 20px;
}
.settings-intro h1 {
  margin: 0 0 6px;
  font-size: 22px;
  font-weight: 700;
  letter-spacing: -0.025em;
  color: var(--aw-text-primary);
}
.settings-intro p {
  margin: 0;
  font-size: 13.5px;
  color: var(--aw-text-tertiary);
}
.card-head-title {
  font-weight: 600;
  font-size: 14px;
  color: var(--aw-text-primary);
}
.who {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  margin-bottom: 18px;
  border-radius: var(--aw-radius-sm);
  background: var(--aw-bg-subtle);
  border: 1px solid var(--aw-border-subtle);
  font-size: 13px;
  color: var(--aw-text-secondary);
}
.who-avatar {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: var(--aw-primary);
  color: var(--aw-text-on-accent);
  font-size: 12px;
  font-weight: 700;
  text-transform: uppercase;
}
.who .uid {
  color: var(--aw-text-tertiary);
  font-family: var(--aw-font-mono);
  font-size: 12px;
}
.form-grid-two {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 16px;
}
.hint {
  font-size: 12px;
  color: var(--aw-text-tertiary);
  margin: 2px 0 18px;
  line-height: 1.65;
}
.form-actions {
  display: flex;
  justify-content: flex-end;
  padding-top: 14px;
  border-top: 1px solid var(--aw-border-subtle);
}
@media (max-width: 640px) {
  .form-grid-two {
    grid-template-columns: 1fr;
  }
}
</style>
