<template>
  <div class="share-root">
    <!-- Header -->
    <div class="share-header">
      <div class="share-header-brand">
        <span class="aw-brand-mark" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M12 3l8 4.5v9L12 21l-8-4.5v-9L12 3z" />
            <path d="M12 12l8-4.5M12 12v9M12 12L4 7.5" />
          </svg>
        </span>
        <span class="logo">Agent Q&amp;A</span>
      </div>
      <div class="share-divider"></div>
      <span v-if="session" class="session-info">
        {{ session.title || '共享对话' }} &middot; {{ formatTime(session.createdAt) }}
      </span>
      <span style="flex: 1;"></span>
      <el-tag size="small" type="info" effect="plain">只读</el-tag>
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
    </div>

    <!-- Loading -->
    <div v-if="loading" class="share-empty">
      <el-icon class="is-loading" style="margin-right: 8px;"><loading /></el-icon>
      加载共享对话中...
    </div>

    <!-- Error -->
    <div v-else-if="error" class="share-empty">
      <div class="share-error-card">
        <el-icon size="28" style="color: var(--aw-danger); margin-bottom: 10px;"><warning-filled /></el-icon>
        <div style="font-weight: 600; color: var(--aw-text-primary); margin-bottom: 4px;">无法访问该分享</div>
        <div style="font-size: 13px; color: var(--aw-text-tertiary);">{{ error }}</div>
      </div>
    </div>

    <!-- Messages -->
    <div v-else ref="bodyRef" class="share-body">
      <div class="share-reading-column">
        <div v-if="session && session.title" class="share-doc-heading">
          <h1>{{ session.title }}</h1>
          <p v-if="session.createdAt">创建于 {{ formatTime(session.createdAt) }} · 公开只读快照</p>
        </div>

        <div v-for="(msg, i) in messages" :key="i" class="share-msg-row">
          <div v-if="msg.role === 'user'" class="user-row">
            <div class="message-user">
              <div v-if="msg.bodyText" class="message-user-text">{{ msg.bodyText }}</div>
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
                  class="chat-image"
                >
                  <template #error>
                    <div class="chat-image-broken">图片不可用</div>
                  </template>
                </el-image>
              </div>
            </div>
          </div>
          <div v-else class="message-agent">
            <div class="agent-msg-header">
              <span class="agent-msg-avatar" aria-hidden="true">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M12 3l8 4.5v9L12 21l-8-4.5v-9L12 3z" />
                  <path d="M12 12l8-4.5M12 12v9M12 12L4 7.5" />
                </svg>
              </span>
              <span>Assistant</span>
            </div>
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
            <template v-if="msg.parsedSegments">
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
                  <div v-show="seg._expanded" class="tool-content">{{ seg.content || seg.input }}</div>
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
            </template>
            <div v-else class="text-segment-wrap">
              <button class="copy-btn" type="button" title="复制 Markdown" @click="copySegment(msg.content)">
                <el-icon><copy-document /></el-icon>
                <span>复制</span>
              </button>
              <div
                class="text-segment md-body"
                @click="handleMarkdownAction"
                @keydown="handleMarkdownAction"
                v-html="renderMarkdown(msg.content)"
              ></div>
            </div>
          </div>
        </div>
      </div>
      <div v-if="messages.length === 0" class="share-empty">暂无消息</div>
    </div>
  </div>
</template>

<script>
/**
 * 分享页组件。保持自包含消息解析实现，对齐主工作台设计系统与深浅主题。
 *
 * @author zhourui(V33215020)
 */
import { ref, onMounted } from 'vue';
import { ElMessage } from 'element-plus';
import { renderMarkdown } from '../lib/formatters.js';
import { handleMarkdownAction } from '../lib/markdown-actions.js';
import { useTheme } from '../composables/useTheme.js';

export default {
  setup() {
    const { isDark, toggleTheme } = useTheme();
    const loading = ref(true);
    const error = ref('');
    const session = ref(null);
    const messages = ref([]);
    const shareToken = ref('');
    const bodyRef = ref(null);

    const copySegment = async (text) => {
      if (!text) return;
      try {
        if (navigator.clipboard && window.isSecureContext) {
          await navigator.clipboard.writeText(text);
        } else {
          const ta = document.createElement('textarea');
          ta.value = text;
          ta.style.position = 'fixed';
          ta.style.opacity = '0';
          document.body.appendChild(ta);
          ta.select();
          document.execCommand('copy');
          document.body.removeChild(ta);
        }
        ElMessage.success('已复制');
      } catch (e) {
        ElMessage.error('复制失败');
      }
    };

    const IMAGE_PATH_RE = /^.+[\/\\][^\/\\]+\.(png|jpe?g|gif|webp|bmp)$/i;
    const parseUserMessage = (text) => {
      if (!text) return { text: '', images: [] };
      const textLines = [];
      const images = [];
      for (const line of String(text).split('\n')) {
        const trimmed = line.trim();
        if (IMAGE_PATH_RE.test(trimmed)) {
          images.push(trimmed);
        } else {
          textLines.push(line);
        }
      }
      return { text: textLines.join('\n').trim(), images: images };
    };
    const imageUrl = (absPath) => '/api/share/'
      + encodeURIComponent(shareToken.value) + '/image?path=' + encodeURIComponent(absPath);

    const formatTime = (isoStr) => {
      if (!isoStr) return '';
      try {
        const d = new Date(isoStr);
        return d.toLocaleString('zh-CN', { year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' });
      } catch (e) { return isoStr; }
    };

    const parseStreamJson = (raw) => {
      if (!raw) return [];
      const segments = [];
      function appendText(text) {
        const last = segments.length > 0 ? segments[segments.length - 1] : null;
        if (last && last.type === 'text') { last.content += text; }
        else { segments.push({ type: 'text', content: text }); }
      }
      const lines = raw.split('\n');
      for (let i = 0; i < lines.length; i++) {
        const line = lines[i].trim();
        if (!line) continue;
        try {
          const json = JSON.parse(line);
          if (json.type === 'stream_event' && json.event) {
            const evt = json.event;
            if (evt.type === 'content_block_start' && evt.content_block) {
              if (evt.content_block.type === 'tool_use') {
                segments.push({ type: 'tool', name: evt.content_block.name, content: '', _expanded: false });
              }
            } else if (evt.type === 'content_block_delta' && evt.delta) {
              if (evt.delta.type === 'text_delta' && evt.delta.text) { appendText(evt.delta.text); }
              else if (evt.delta.type === 'input_json_delta' && evt.delta.partial_json) {
                for (let j = segments.length - 1; j >= 0; j--) {
                  if (segments[j].type === 'tool') { segments[j].content += evt.delta.partial_json; break; }
                }
              }
            }
          } else if (json.type === 'user' && json.message && json.message.content) {
            for (const block of json.message.content) {
              if (block.type === 'tool_result') {
                let result = '';
                if (json.tool_use_result && typeof json.tool_use_result === 'string') { result = json.tool_use_result; }
                else if (typeof block.content === 'string') { result = block.content; }
                if (result) {
                  if (result.length > 2000) { result = result.substring(0, 2000) + '\n... (truncated)'; }
                  let merged = false;
                  for (let j = segments.length - 1; j >= 0; j--) {
                    if (segments[j].type === 'tool') { segments[j].content = (segments[j].content || '') + '\n' + result; merged = true; break; }
                  }
                  if (!merged) { segments.push({ type: 'tool', name: 'Tool Result', content: result, _expanded: false }); }
                }
              }
            }
          } else if (json.type === 'result' && json.result) {
            const hasText = segments.some(s => s.type === 'text' && s.content.trim());
            if (!hasText) { segments.push({ type: 'text', content: json.result }); }
          }
        } catch (e) {}
      }
      return segments;
    };

    const isStreamJson = (content) => {
      if (!content) return false;
      const lines = String(content).split('\n');
      let scanned = 0;
      for (let i = 0; i < lines.length && scanned < 10; i++) {
        const line = lines[i].trim();
        if (!line) continue;
        scanned++;
        if (line.charAt(0) !== '{') continue;
        try { return typeof JSON.parse(line).type === 'string'; } catch (e) {}
      }
      return false;
    };

    const mapMessages = (rawMsgs) => (rawMsgs || []).map(msg => {
      let recall = null;
      if (msg.role === 'assistant' && msg.recall) {
        try { recall = JSON.parse(msg.recall); } catch (e) { recall = null; }
      }
      if (msg.role === 'assistant' && isStreamJson(msg.content)) {
        return Object.assign({}, msg, { parsedSegments: parseStreamJson(msg.content), recall: recall, recallOpen: false });
      }
      if (msg.role === 'user') {
        const parsed = parseUserMessage(msg.content);
        return Object.assign({}, msg, { bodyText: parsed.text, images: parsed.images });
      }
      return Object.assign({}, msg, { recall: recall, recallOpen: false });
    });

    const loadShared = async () => {
      const res = await fetch('/api/share/' + encodeURIComponent(shareToken.value));
      if (!res.ok) {
        throw new Error(res.status === 404 ? '分享链接无效或已过期' : '加载失败');
      }
      const data = await res.json();
      if (data.error) { throw new Error(data.error); }
      session.value = data;
      document.title = (data.title || '共享对话') + ' - Agent Q&A';
      messages.value = mapMessages(data.messages);
    };

    onMounted(async () => {
      const params = new URLSearchParams(window.location.search);
      const token = params.get('token');
      if (!token) {
        loading.value = false;
        error.value = '缺少分享 token';
        return;
      }
      shareToken.value = token;
      try {
        await loadShared();
      } catch (e) {
        error.value = e.message || '加载分享对话失败';
      } finally {
        loading.value = false;
      }
    });

    return {
      isDark,
      toggleTheme,
      loading,
      error,
      session,
      messages,
      bodyRef,
      renderMarkdown,
      copySegment,
      handleMarkdownAction,
      imageUrl,
      formatTime,
    };
  },
};
</script>

<style>
.share-root {
  height: 100%;
  display: flex;
  flex-direction: column;
  background: var(--aw-bg-canvas);
}
.share-header {
  display: flex;
  align-items: center;
  padding: 0 20px;
  gap: 12px;
  background: var(--aw-bg-glass);
  backdrop-filter: blur(10px);
  -webkit-backdrop-filter: blur(10px);
  border-bottom: 1px solid var(--aw-border-subtle);
  height: 54px;
  flex-shrink: 0;
}
.share-header-brand {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
.share-header .logo {
  font-weight: 700;
  font-size: 14px;
  letter-spacing: -0.02em;
  color: var(--aw-text-primary);
  white-space: nowrap;
}
.share-divider {
  width: 1px;
  height: 18px;
  background: var(--aw-border);
  flex-shrink: 0;
}
.share-header .session-info {
  font-size: 13px;
  color: var(--aw-text-tertiary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.share-body {
  flex: 1;
  overflow-y: auto;
  padding: 28px 20px 56px;
  background: var(--aw-bg-canvas);
}
.share-reading-column {
  max-width: 820px;
  margin: 0 auto;
  display: flex;
  flex-direction: column;
  gap: 24px;
}
.share-doc-heading {
  padding-bottom: 16px;
  border-bottom: 1px solid var(--aw-border-subtle);
}
.share-doc-heading h1 {
  margin: 0 0 6px;
  font-size: 22px;
  font-weight: 700;
  letter-spacing: -0.02em;
  color: var(--aw-text-primary);
}
.share-doc-heading p {
  margin: 0;
  font-size: 12.5px;
  color: var(--aw-text-tertiary);
}
.share-empty {
  display: flex;
  align-items: center;
  justify-content: center;
  height: 100%;
  color: var(--aw-text-tertiary);
  font-size: 14px;
}
.share-error-card {
  padding: 28px 32px;
  border-radius: var(--aw-radius-lg);
  border: 1px solid var(--aw-border);
  background: var(--aw-bg-surface);
  box-shadow: var(--aw-shadow-sm);
  text-align: center;
  max-width: 380px;
}
</style>
