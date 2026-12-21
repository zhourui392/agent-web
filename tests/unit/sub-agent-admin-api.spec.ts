/**
 * 管理员子 Agent API 客户端与删除入口契约测试。
 *
 * @author alex
 * @since 2026-12-21
 */
import { readFile } from 'node:fs/promises';
import { describe, expect, it, vi } from 'vitest';
import {
  createSubAgentAdminApi,
  SubAgentAdminApiError,
} from '../../frontend/js/admin/api/sub-agents.js';

describe('Sub-agent admin API delete', () => {
  it('sends DELETE with If-Match and resolves cleanly on 204', async () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response(null, { status: 204 }));
    const api = createSubAgentAdminApi(fetchMock);

    await expect(api.remove('agent-1', 4)).resolves.toBeUndefined();

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/admin/sub-agents/agent-1',
      expect.objectContaining({
        method: 'DELETE',
        credentials: 'same-origin',
        headers: expect.objectContaining({
          Accept: 'application/json',
          'If-Match': '4',
        }),
      }),
    );
  });

  it('throws SubAgentAdminApiError with backend message on 409 conflict', async () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response(
      JSON.stringify({ code: 'SUB_AGENT_IN_USE', message: '该子 agent 仍被编排模式引用（走查模式）' }),
      { status: 409, headers: { 'Content-Type': 'application/json' } },
    ));
    const api = createSubAgentAdminApi(fetchMock);

    await expect(api.remove('agent-1', 2)).rejects.toMatchObject({
      name: SubAgentAdminApiError.name,
      status: 409,
      message: '该子 agent 仍被编排模式引用（走查模式）',
    });
  });

  it('wires delete confirmation button in SubAgents.vue', async () => {
    const page = await readFile(
      new URL('../../frontend/js/admin/pages/SubAgents.vue', import.meta.url),
      'utf8',
    );

    expect(page).toContain('data-test="sub-agent-delete-btn"');
    expect(page).toContain('ElMessageBox.confirm');
    expect(page).toContain('api.remove(');
  });
});
