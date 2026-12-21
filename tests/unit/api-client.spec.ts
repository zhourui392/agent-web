/**
 * Regression tests for API client header merging.
 *
 * @author zhourui
 * @since 2026-12-20
 */
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiError, fetchJson, postJson, putJson } from '../../frontend/js/api/client';

describe('api client postJson/putJson headers', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('preserves Content-Type application/json when custom headers like Idempotency-Key are provided', async () => {
    const fetchMock = vi.fn(async () => new Response(JSON.stringify({ ok: true }), { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);

    await postJson('/api/chat/session/s1/mode-switch', { targetModeId: 'm1' }, {
      headers: { 'Idempotency-Key': 'idem-123' },
    });

    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
    const headers = new Headers(init.headers);
    expect(headers.get('Content-Type')).toBe('application/json');
    expect(headers.get('Idempotency-Key')).toBe('idem-123');
    expect(init.method).toBe('POST');
  });

  it('allows explicit Content-Type override and merges headers for putJson', async () => {
    const fetchMock = vi.fn(async () => new Response(JSON.stringify({ ok: true }), { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);

    await putJson('/api/example', { a: 1 }, {
      headers: { 'If-Match': '3', 'Content-Type': 'application/merge-patch+json' },
    });

    const [, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
    const headers = new Headers(init.headers);
    expect(headers.get('Content-Type')).toBe('application/merge-patch+json');
    expect(headers.get('If-Match')).toBe('3');
    expect(init.method).toBe('PUT');
  });

  it('extracts error message from body.message, body.error, and falls back to HTTP status', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({ message: 'Bad input' }), { status: 400 })));
    await expect(fetchJson('/api/a')).rejects.toMatchObject({ status: 400, message: 'Bad input' });

    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({ error: 'Path out of allowed roots: /x' }), { status: 400 })));
    await expect(fetchJson('/api/b')).rejects.toMatchObject({ status: 400, message: 'Path out of allowed roots: /x' });

    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({ error: 'Stale plan version' }), { status: 409 })));
    await expect(fetchJson('/api/c')).rejects.toBeInstanceOf(ApiError);
    await expect(fetchJson('/api/c')).rejects.toMatchObject({ status: 409, message: 'Stale plan version' });

    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({ error: '   ' }), { status: 500 })));
    await expect(fetchJson('/api/d')).rejects.toMatchObject({ status: 500, message: 'HTTP 500' });

    vi.stubGlobal('fetch', vi.fn(async () => new Response('', { status: 500 })));
    await expect(fetchJson('/api/e')).rejects.toMatchObject({ status: 500, message: 'HTTP 500' });
  });
});
