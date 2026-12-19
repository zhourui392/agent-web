import { expect, test } from '@playwright/test';
import * as path from 'path';
import { gotoAdminMenu } from './_admin';

const REPO_ROOT = path.resolve(__dirname, '../..');
const INPUT = 'textarea[placeholder*="输入你的问题"]';
const AGY_REPLY = 'Antigravity 诊断结论: 已通过 agy CLI 完成验证。';

test('desktop: 选择 Antigravity → 对话/工具/多轮/模式切换器/历史/回退/分享', async ({ page }) => {
  const marker = 'AGY-CHAT-' + Date.now();
  await page.goto('/');
  await expect(page.locator(INPUT)).toBeEnabled({ timeout: 10_000 });

  const codexRadio = page.locator('.topbar').getByRole('radio', { name: 'Codex' });
  const agyRadio = page.locator('.topbar').getByRole('radio', { name: 'Antigravity' });
  await expect(codexRadio).toBeVisible();
  await expect(agyRadio).toBeVisible();

  await agyRadio.locator('..').click();
  await expect(agyRadio).toBeChecked();

  const createReqP = page.waitForRequest(req =>
    req.url().endsWith('/api/chat/session') && req.method() === 'POST');
  await page.locator(INPUT).fill(marker + ' turn-1');
  await page.getByRole('button', { name: '发送' }).click();

  const createReq = await createReqP;
  expect(createReq.postDataJSON()).toMatchObject({ agentType: 'ANTIGRAVITY' });
  const createResp = await createReq.response();
  const createdSession = await createResp!.json() as { sessionId: string };

  await expect(page.locator('.message-agent .text-segment').last())
    .toContainText(AGY_REPLY, { timeout: 15_000 });
  await expect(page.getByRole('button', { name: '停止' })).toHaveCount(0, { timeout: 10_000 });
  await expect(page.locator('.message-agent').last()).toContainText('run_command');
  await expect(page.locator('.topbar .locked-radio-group')).toBeVisible();
  await expect(agyRadio).toBeChecked();
  await expect(page.locator('.topbar .mode-switcher')).toBeVisible();

  // Turn 2 in same session
  await page.locator(INPUT).fill(marker + ' turn-2');
  await page.getByRole('button', { name: '发送' }).click();
  await expect(page.locator('.message-agent .text-segment').last())
    .toContainText(AGY_REPLY, { timeout: 15_000 });
  await expect(page.getByRole('button', { name: '停止' })).toHaveCount(0, { timeout: 10_000 });

  // Share API round-trip
  const shareResp = await page.request.post(`/api/chat/session/${encodeURIComponent(createdSession.sessionId)}/share`);
  expect(shareResp.ok()).toBeTruthy();
  const { shareToken } = await shareResp.json() as { shareToken: string };
  expect(shareToken).toBeTruthy();
  await page.goto(`/share.html?token=${encodeURIComponent(shareToken)}`);
  await expect(page.getByText('只读', { exact: true })).toBeVisible({ timeout: 10_000 });
  await expect(page.locator('.message-user-text').filter({ hasText: marker }).first()).toBeVisible({ timeout: 5_000 });
  await expect(page.locator('.message-agent .text-segment').filter({ hasText: AGY_REPLY }).first()).toBeVisible({ timeout: 5_000 });

  // History reload + resume + rewind
  await page.goto('/');
  await expect(page.locator(INPUT)).toBeEnabled({ timeout: 10_000 });
  const item = page.locator('.history-item').filter({ hasText: marker });
  await expect(item).toBeVisible({ timeout: 10_000 });
  await expect(item.locator('.agent-tag-antigravity')).toContainText('Antigravity');

  await item.locator('[title="继续对话"]').click();
  await expect(page.locator('.message-user-text').filter({ hasText: marker + ' turn-2' }))
    .toBeVisible({ timeout: 10_000 });
  await expect(page.locator('.rewind-btn').last()).toBeVisible({ timeout: 10_000 });
  await page.locator('.rewind-btn').last().click();
  await page.getByRole('button', { name: '确认回退' }).click();
  await expect(page.locator('.message-user-text').filter({ hasText: marker + ' turn-2' }))
    .toHaveCount(0, { timeout: 5_000 });
  await expect(page.locator(INPUT)).toHaveValue(new RegExp(marker + ' turn-2'));

  // Admin conversations verification for the seeded Antigravity session
  await gotoAdminMenu(page, '对话记录');
  await page.getByPlaceholder('搜索标题 / 用户名 / 工号').fill(marker);
  await page.getByRole('button', { name: '搜索' }).click();
  const row = page.locator('.el-table__row').filter({ hasText: marker }).first();
  await expect(row).toBeVisible({ timeout: 10_000 });
  await expect(row.locator('.el-tag--success')).toContainText('ANTIGRAVITY');
  await page.getByRole('button', { name: '查看' }).first().click();
  const drawer = page.locator('.el-drawer').filter({ hasText: '会话 ID' });
  await expect(drawer).toBeVisible({ timeout: 5_000 });
  await expect(drawer).toContainText(AGY_REPLY, { timeout: 5_000 });
});

test('mobile: 抽屉中可以选择 Antigravity', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/');
  await page.locator('.hamburger-btn').click();
  const agyRadio = page.locator('.el-drawer').getByRole('radio', { name: 'Antigravity' });
  await expect(agyRadio).toBeVisible({ timeout: 10_000 });
  await agyRadio.locator('..').click();
  await expect(agyRadio).toBeChecked();
});

test('scheduled task: 可选择 Antigravity 并立即执行生成会话', async ({ page }) => {
  const marker = 'AGY-TASK-' + Date.now();
  await page.goto('/');
  await expect(page.locator(INPUT)).toBeEnabled({ timeout: 10_000 });

  await page.getByRole('button', { name: /定时任务/ }).click();
  const manager = page.locator('.el-dialog', { hasText: '定时任务管理' });
  await expect(manager).toBeVisible({ timeout: 5_000 });

  await manager.getByRole('button', { name: /新建/ }).click();
  const editor = page.locator('.el-dialog', { hasText: '新建定时任务' });
  await expect(editor).toBeVisible({ timeout: 5_000 });

  await editor.locator('input').nth(0).fill(marker);
  await editor.locator('input').nth(1).fill('0 0 9 * * ?');
  await editor.locator('textarea').fill('check antigravity scheduled');
  await editor.locator('input').nth(2).fill(REPO_ROOT);

  const taskAgentGroup = editor.locator('[data-test="task-agent-select"]');
  const agyTaskOption = taskAgentGroup.getByRole('radio', { name: 'Antigravity' });
  await expect(agyTaskOption).toBeVisible();
  await agyTaskOption.locator('..').click();
  await expect(agyTaskOption).toBeChecked();

  await editor.getByRole('button', { name: /^保存$/ }).click();
  await expect(editor).not.toBeVisible({ timeout: 5_000 });

  const row = manager.locator('div[style*="border-bottom"]').filter({ hasText: marker });
  await expect(row).toBeVisible({ timeout: 5_000 });
  await expect(row.locator('.el-tag').filter({ hasText: 'ANTIGRAVITY' })).toBeVisible();

  // Trigger run immediately and verify an ANTIGRAVITY session is recorded
  await row.locator('button').nth(0).click();
  await expect(page.locator('.el-message--success').filter({ hasText: /任务已触发/ }))
    .toBeVisible({ timeout: 5_000 });

  await expect(async () => {
    const resp = await page.request.get('/api/chat/sessions?page=1&size=50');
    expect(resp.ok()).toBeTruthy();
    const sessions = await resp.json() as Array<{ agentType?: string; title?: string; messageCount?: number }>;
    const matched = sessions.find(s => s.agentType === 'ANTIGRAVITY' && (s.title || '').includes(marker));
    expect(matched).toBeTruthy();
    expect(matched!.messageCount || 0).toBeGreaterThanOrEqual(2);
  }).toPass({ timeout: 15_000 });

  // Clean up test task
  await row.locator('button').nth(3).click();
  const confirm = page.locator('.el-message-box', { hasText: '确定删除' });
  await expect(confirm).toBeVisible({ timeout: 3_000 });
  await confirm.getByRole('button', { name: /^删除$/ }).click();
  await expect(row).toHaveCount(0, { timeout: 5_000 });
});

test('admin: 默认模型可切 Antigravity 并恢复 Codex；工具分析可选 Antigravity', async ({ page }) => {
  await page.goto('/admin/settings.html');
  const select = page.locator('[data-test="chat-agent-select"]');
  await expect(select).toBeVisible({ timeout: 10_000 });

  try {
    await select.click();
    const agyOpt = page.locator('.el-select-dropdown__item').filter({ hasText: /^ANTIGRAVITY$/ });
    await expect(agyOpt).toBeVisible({ timeout: 5_000 });
    await agyOpt.click();
    await page.locator('[data-test="save-settings"]').click();
    await expect(page.locator('.el-message--success').filter({ hasText: '默认模型已保存' }))
      .toBeVisible({ timeout: 5_000 });

    await page.reload();
    await expect(page.locator('[data-test="chat-agent-select"]')).toContainText('ANTIGRAVITY', { timeout: 10_000 });
  } finally {
    const restore = await page.request.put('/api/admin-settings/agent-models', {
      data: { chatDefaultAgent: 'CODEX' },
    });
    expect(restore.ok()).toBeTruthy();
  }

  await page.goto('/admin/tool-invocation-analytics.html');
  const providerFilter = page.locator('[data-test="provider-filter"]');
  await expect(providerFilter).toBeVisible({ timeout: 10_000 });
  await providerFilter.click();
  await expect(page.locator('.el-select-dropdown__item').filter({ hasText: /^Antigravity$/ }))
    .toBeVisible({ timeout: 5_000 });
});
