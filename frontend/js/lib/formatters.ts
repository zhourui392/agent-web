/**
 * 前端纯函数 lib (ES module): 浏览器挂 window.AgentFormatters, Node/Vitest 走 ES import。
 *
 * 抽出原因: app.js 单文件 2000+ 行 setup() 闭包,内嵌纯函数没法独立单测。
 * 这些函数无副作用、不依赖 Vue 响应式,适合下沉到独立模块。
 *
 * 严格照搬 app.js 原实现 (formatSize / renderMarkdown / parseUserMessage /
 * imageUrl / formatTime / formatBeijingDateTime / escapeHtml),行为必须完全等价 -- 任何细微差异都会
 * 让聊天消息和文档视图出现回归。
 */
import { Marked } from 'marked';
import DOMPurify from 'dompurify';
import hljs from 'highlight.js/lib/common';

const SAFE_CODE_LANG_RE = /^[a-z0-9_+-]+$/i;

function escapeCodeHtml(text: string): string {
  return text
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

const markedInstance = new Marked({ breaks: false });
markedInstance.use({
  renderer: {
    // marked v12 签名：code(code, infostring, escaped)
    code(code: string, infostring: string | undefined): string {
      const rawLang = (infostring || '').trim().split(/\s+/)[0] || '';
      const normalizedLang = rawLang.toLowerCase();
      const safeLang = normalizedLang && SAFE_CODE_LANG_RE.test(normalizedLang)
        ? normalizedLang
        : '';
      const langLabel = safeLang || 'text';
      let highlighted: string;
      if (safeLang && hljs.getLanguage(safeLang)) {
        try {
          highlighted = hljs.highlight(code, { language: safeLang, ignoreIllegals: true }).value;
        } catch {
          highlighted = escapeCodeHtml(code);
        }
      } else {
        highlighted = escapeCodeHtml(code);
      }
      const classAttr = safeLang ? `hljs language-${safeLang}` : 'hljs';
      // 遵循 DOMPurify FORBID_TAGS=['button'] 与 ALLOW_DATA_ATTR=false 策略
      return `<div class="md-code-block"><div class="md-code-header"><span class="md-code-lang">${escapeCodeHtml(langLabel)}</span><span class="md-code-copy" role="button" tabindex="0" title="复制代码">复制</span></div><pre><code class="${classAttr}">${highlighted}</code></pre></div>`;
    },
  },
});

export var IMAGE_PATH_RE: RegExp = /^.+[\/\\][^\/\\]+\.(png|jpe?g|gif|webp|bmp)$/i;

export function formatSize(bytes: number | null | undefined): string {
  if (bytes == null) return '';
  if (bytes < 1024) return bytes + ' B';
  if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + ' KB';
  return (bytes / (1024 * 1024)).toFixed(1) + ' MB';
}

export function renderMarkdown(text: string | null | undefined): string {
  if (!text) return '';
  var cleaned = text.replace(/\n{3,}/g, '\n\n');
  try {
    // DOMPurify 在无 DOM 环境 (Node/Vitest) 下 isSupported=false 且不带 sanitize,
    // 此时必须走下面的 fail-closed 转义 -- 绝不能把 marked 生成的未净化 HTML 交出去。
    if (markedInstance && DOMPurify && DOMPurify.isSupported && DOMPurify.sanitize) {
      var rendered = markedInstance.parse(cleaned) as string;
      return DOMPurify.sanitize(rendered, {
        USE_PROFILES: { html: true },
        ALLOW_DATA_ATTR: false,
        ALLOW_UNKNOWN_PROTOCOLS: false,
        FORBID_TAGS: ['style', 'iframe', 'object', 'embed', 'form', 'input', 'button',
          'textarea', 'select', 'option']
      });
    }
  } catch (e) { /* fallback */ }
  // 净化器缺失/异常时 fail-closed：不返回 marked 生成的未信任 HTML。
  return escapeHtml(cleaned);
}

export function parseUserMessage(text: string | null | undefined): { text: string; images: string[] } {
  if (!text) return { text: '', images: [] };
  var textLines: string[] = [];
  var images: string[] = [];
  var lines = String(text).split('\n');
  for (var i = 0; i < lines.length; i++) {
    var line = lines[i];
    var trimmed = line.trim();
    if (IMAGE_PATH_RE.test(trimmed)) {
      images.push(trimmed);
    } else {
      textLines.push(line);
    }
  }
  return { text: textLines.join('\n').trim(), images: images };
}

export function imageUrl(absPath: string): string {
  return '/api/fs/image?path=' + encodeURIComponent(absPath);
}

export function formatTime(isoStr: string | null | undefined): string {
  if (!isoStr) return '';
  try {
    var d = new Date(isoStr);
    return d.toLocaleString('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' });
  } catch (e) { return isoStr; }
}

export function formatBeijingDateTime(isoStr: string | null | undefined): string {
  if (!isoStr) return '';
  try {
    var d = new Date(isoStr);
    if (Number.isNaN(d.getTime())) return isoStr;
    var parts = new Intl.DateTimeFormat('zh-CN', {
      timeZone: 'Asia/Shanghai',
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit',
      hourCycle: 'h23'
    }).formatToParts(d);
    var values: Record<string, string> = {};
    for (var i = 0; i < parts.length; i++) {
      if (parts[i].type !== 'literal') {
        values[parts[i].type] = parts[i].value;
      }
    }
    return values.year + '-' + values.month + '-' + values.day
      + ' ' + values.hour + ':' + values.minute + ':' + values.second;
  } catch (e) { return isoStr; }
}

export function escapeHtml(text: string | null | undefined): string {
  if (!text) return '';
  return text.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/\n/g, '<br>');
}

/**
 * 判定 assistant 消息内容是否为 stream-json blob(应交给 parseStreamJson 渲染)。
 * CLI 的 stderr 告警(如 workspace 未信任的 "Ignoring N permissions.allow entries...")
 * 会经 redirectErrorStream 混入 stdout 头部,导致首行不是 JSON -- 因此不能只看
 * content.startsWith('{'),而要在头部窗口内找第一条带 type 字段的 JSON 行。
 * 窗口只扫头部:stderr 噪音只会出现在进程启动阶段;不扫全文,避免把正文里
 * 含 JSON 示例的纯文本消息误判(误判会让 parseStreamJson 丢弃全部正文)。
 */
var STREAM_JSON_HEAD_SCAN_LINES = 10;

export function isStreamJson(content: string | null | undefined): boolean {
  if (!content) return false;
  var lines = String(content).split('\n');
  var scanned = 0;
  for (var i = 0; i < lines.length && scanned < STREAM_JSON_HEAD_SCAN_LINES; i++) {
    var line = lines[i].trim();
    if (!line) continue;
    scanned++;
    if (line.charAt(0) !== '{') continue;
    try {
      return typeof (JSON.parse(line) as any).type === 'string';
    } catch (e) { /* 非法 JSON,继续扫后续行 */ }
  }
  return false;
}

/**
 * 把已落库的 stream-json blob 解析成渲染用的 segment 数组(text / tool / file_change / mcp_tool_call / tool_result)。
 * 纯函数,无副作用,供 ChatPanel(恢复会话)、主控台历史抽屉、诊断详情 共用。
 * 与 app.js 原内联实现行为等价 -- 任何差异都会让历史/诊断渲染回归。
 */
type RuntimeToolStatus = 'RUNNING' | 'SUCCEEDED' | 'FAILED';

type StreamToolSegment = {
  name: string;
  content: string;
  callId?: string;
  status?: RuntimeToolStatus;
  durationMs?: number;
};

export type StreamSegment =
  | { type: 'text'; content: string }
  | ({ type: 'tool' } & StreamToolSegment)
  | { type: 'file_change'; content: string; relativePath?: string; changeType?: string; repositoryKey?: string }
  | ({ type: 'mcp_tool_call' } & StreamToolSegment);

type StreamToolResult = {
  tool_use_id?: string;
  name?: string;
  content?: unknown;
  status?: unknown;
  is_error?: boolean;
  durationMs?: unknown;
};

function readToolStatus(value: unknown): RuntimeToolStatus | undefined {
  if (value === 'RUNNING' || value === 'SUCCEEDED' || value === 'FAILED') return value;
}

function readToolResultStatus(block: StreamToolResult) {
  const status = readToolStatus(block.status);
  if (status) return status;
  if (block.is_error === true) return 'FAILED';
  if (typeof block.tool_use_id === 'string' && block.content === 'SUCCEEDED') return 'SUCCEEDED';
}

function readToolResultContent(content: unknown, toolOutput: unknown) {
  const output = typeof toolOutput === 'string' && toolOutput ? toolOutput : content;
  if (typeof output !== 'string') return '';
  if (output.length <= 2000) return output;
  return output.substring(0, 2000) + '\n... (共 ' + output.length + ' 字符，已截断)';
}

function findLatestToolSegment(segments: StreamSegment[], callId?: string) {
  for (let index = segments.length - 1; index >= 0; index--) {
    const segment = segments[index];
    if ((segment.type === 'tool' || segment.type === 'mcp_tool_call')
        && (!callId || segment.callId === callId)) return segment;
  }
}

function readToolDuration(value: unknown) {
  if (typeof value === 'number' && Number.isSafeInteger(value) && value >= 0) return value;
}

function applyToolResult(segments: StreamSegment[], block: StreamToolResult, toolOutput: unknown) {
  const callId = typeof block.tool_use_id === 'string' ? block.tool_use_id : undefined;
  const status = readToolResultStatus(block);
  const content = readToolResultContent(block.content, toolOutput);
  if (!content && !status) return;

  const existing = findLatestToolSegment(segments, callId);
  const segment: Extract<StreamSegment, { type: 'tool' | 'mcp_tool_call' }> =
    existing ?? { type: 'tool', name: block.name || 'Tool Result', content };
  if (callId) segment.callId = callId;
  if (status) segment.status = status;
  const durationMs = readToolDuration(block.durationMs);
  if (durationMs !== undefined) segment.durationMs = durationMs;
  if (!existing) segments.push(segment);
  else if (content) existing.content += '\n' + content;
}

export function parseStreamJson(raw: string | null | undefined): StreamSegment[] {
  if (!raw) return [];
  var segments: StreamSegment[] = [];

  function appendText(text: string) {
    var last = segments.length > 0 ? segments[segments.length - 1] : null;
    if (last && last.type === 'text') {
      last.content += text;
    } else {
      segments.push({ type: 'text', content: text });
    }
  }

  var lines = raw.split('\n');
  for (var i = 0; i < lines.length; i++) {
    var line = lines[i].trim();
    if (!line) continue;
    try {
      var json: any = JSON.parse(line);
      if (json.type === 'stream_event' && json.event) {
        var evt = json.event;
        if (evt.type === 'content_block_start' && evt.content_block) {
          if (evt.content_block.type === 'tool_use') {
            const callId = typeof evt.content_block.id === 'string'
              ? evt.content_block.id : undefined;
            const existing = callId && segments.find(segment =>
              (segment.type === 'tool' || segment.type === 'mcp_tool_call')
              && segment.callId === callId);
            if (!existing) {
              const segment: StreamSegment = {
                type: 'tool', name: evt.content_block.name, content: '',
              };
              if (callId) segment.callId = callId;
              const status = readToolStatus(evt.content_block.status);
              if (status) segment.status = status;
              segments.push(segment);
            }
          } else if (evt.content_block.type === 'mcp_tool_call') {
            const callId = typeof evt.content_block.id === 'string'
              ? evt.content_block.id : undefined;
            const existing = callId && segments.find(segment =>
              (segment.type === 'tool' || segment.type === 'mcp_tool_call')
              && segment.callId === callId);
            if (!existing) {
              const segment: StreamSegment = {
                type: 'mcp_tool_call',
                name: evt.content_block.name || 'mcp_tool', content: '',
              };
              if (callId) segment.callId = callId;
              segments.push(segment);
            }
          } else if (evt.content_block.type === 'file_change') {
            segments.push({
              type: 'file_change',
              content: '',
              relativePath: evt.content_block.relativePath || '',
              changeType: evt.content_block.changeType || '',
              repositoryKey: evt.content_block.repositoryKey || '',
            });
          }
        } else if (evt.type === 'content_block_delta' && evt.delta) {
          if (evt.delta.type === 'text_delta' && evt.delta.text) {
            appendText(evt.delta.text);
          } else if (evt.delta.type === 'input_json_delta' && evt.delta.partial_json) {
            for (var j = segments.length - 1; j >= 0; j--) {
              if (segments[j].type === 'tool' || segments[j].type === 'mcp_tool_call') {
                segments[j].content += evt.delta.partial_json;
                break;
              }
            }
          }
        }
      } else if (json.type === 'user' && json.message && json.message.content) {
        for (var b = 0; b < json.message.content.length; b++) {
          var block = json.message.content[b];
          if (block.type === 'tool_result') {
            applyToolResult(segments, block, json.tool_use_result);
          }
        }
      } else if (json.type === 'result' && json.result) {
        var hasText = segments.some(function (s) { return s.type === 'text' && s.content.trim(); });
        if (!hasText) {
          segments.push({ type: 'text', content: json.result });
        }
      }
    } catch (e) { /* skip non-JSON */ }
  }
  return segments;
}

/**
 * 将公共 Runtime 的 agent_chunk 事件载荷转换为 ChatPanel 使用的 stream-json 行。
 * Runtime 事件额外携带 runtimeSequence，正文位于 content 字段；转换后可与旧
 * ChatRun 的 chunk 事件共用同一套增量渲染和工具片段状态机。
 */
export function agentChunkToStreamJson(data: string | null | undefined): string | null {
  if (!data) return null;
  try {
    const payload = JSON.parse(data) as { content?: unknown };
    if (typeof payload.content !== 'string') return null;
    return JSON.stringify({
      type: 'stream_event',
      event: {
        type: 'content_block_delta',
        index: 0,
        delta: { type: 'text_delta', text: payload.content },
      },
    });
  } catch (e) {
    return null;
  }
}

/**
 * 将公共 Runtime 的工具开始事件转换为旧 ChatRun 使用的工具片段事件。
 * 这样 ChatPanel 可以在工具真正结束前先显示工具调用，而不是等 terminal
 * 事件触发 reloadMessages 后一次性展示完整结果。
 */
export function runtimeToolStartedToStreamJson(data: string | null | undefined): string | null {
  if (!data) return null;
  try {
    const payload = JSON.parse(data) as {
      tool?: unknown;
      callId?: unknown;
      status?: unknown;
      commandContent?: unknown;
    };
    if (typeof payload.tool !== 'string' || typeof payload.callId !== 'string') return null;
    const events: Record<string, unknown>[] = [{
      type: 'stream_event',
      event: {
        type: 'content_block_start',
        index: 0,
        content_block: {
          type: 'tool_use', id: payload.callId, name: payload.tool, input: {}, status: payload.status,
        },
      },
    }];
    if (typeof payload.commandContent === 'string' && payload.commandContent) {
      events.push({
        type: 'stream_event',
        event: {
          type: 'content_block_delta',
          index: 0,
          delta: {
            type: 'input_json_delta',
            partial_json: JSON.stringify({ command: payload.commandContent }),
          },
        },
      });
    }
    return events.map(event => JSON.stringify(event)).join('\n');
  } catch (e) {
    return null;
  }
}

/** 将公共 Runtime 的工具完成事件转换为工具结果片段事件。 */
export function runtimeToolFinishedToStreamJson(data: string | null | undefined): string | null {
  if (!data) return null;
  try {
    const payload = JSON.parse(data) as {
      tool?: unknown;
      callId?: unknown;
      status?: unknown;
      durationMs?: unknown;
      outputContent?: unknown;
    };
    if (typeof payload.callId !== 'string') return null;
    const output = typeof payload.outputContent === 'string' ? payload.outputContent : '';
    return JSON.stringify({
      type: 'user',
      message: {
        content: [{
          type: 'tool_result',
          tool_use_id: payload.callId,
          name: payload.tool,
          content: output,
          status: payload.status,
          durationMs: payload.durationMs,
          is_error: payload.status === 'FAILED',
        }],
      },
    });
  } catch (e) {
    return null;
  }
}
