/**
 * Markdown 代码块交互事件委托：处理 .md-code-copy 的点击与键盘复制操作。
 *
 * 配合 DOMPurify 禁 <button> 策略，渲染结果采用 <span class="md-code-copy" role="button" tabindex="0">。
 *
 * @author alex
 * @since 2026-12-19
 */
import { ElMessage } from 'element-plus';
import { copyToClipboard } from './clipboard.js';

const copyResetTimers = new WeakMap<HTMLElement, ReturnType<typeof setTimeout>>();

export async function handleMarkdownAction(event: Event): Promise<void> {
  if (event instanceof KeyboardEvent) {
    if (event.key !== 'Enter' && event.key !== ' ') return;
  }

  const target = event.target as HTMLElement | null;
  const copyTrigger = target?.closest?.('.md-code-copy') as HTMLElement | null;
  if (!copyTrigger) return;

  if (event instanceof KeyboardEvent) {
    event.preventDefault();
  }
  event.stopPropagation();

  const block = copyTrigger.closest('.md-code-block');
  const codeEl = block?.querySelector('pre code');
  const text = codeEl?.textContent ?? '';
  if (!text) return;

  const ok = await copyToClipboard(text);
  if (!ok) {
    ElMessage.error('复制失败');
    return;
  }

  const prevTimer = copyResetTimers.get(copyTrigger);
  if (prevTimer) clearTimeout(prevTimer);

  copyTrigger.textContent = '已复制';
  copyTrigger.classList.add('is-copied');
  ElMessage.success('代码已复制');

  const timer = setTimeout(() => {
    copyTrigger.textContent = '复制';
    copyTrigger.classList.remove('is-copied');
    copyResetTimers.delete(copyTrigger);
  }, 1800);
  copyResetTimers.set(copyTrigger, timer);
}
