/**
 * Workbench delivery API client 契约。
 *
 * @author alex
 * @since 2026-09-08
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  confirmDeliveryHandoff,
  listStageDeliveries,
  reviseDeliveryCandidate,
} from '../../frontend/js/api/workbench-delivery.js';

type FetchMock = ReturnType<typeof vi.fn>;

function jsonResponse(status = 200, body: unknown = {}): Response {
  return {
    ok: status >= 200 && status < 300,
    status,
    text: vi.fn().mockResolvedValue(JSON.stringify(body)),
  } as unknown as Response;
}

describe('workbench delivery API client', () => {
  let fetchMock: FetchMock;

  beforeEach(() => {
    fetchMock = vi.fn().mockResolvedValue(jsonResponse(200, {
      items: [],
      nextCursor: null,
      contextVersion: 0,
    }));
    vi.stubGlobal('fetch', fetchMock);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it('lists stage deliveries with contextVersion', async () => {
    await listStageDeliveries('wb-1', 'stage-req', 20);
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/workbenches/wb-1/stages/stage-req/deliveries?limit=20',
      undefined,
    );
  });

  it('posts handoff with Idempotency-Key and If-Match', async () => {
    fetchMock.mockResolvedValue(jsonResponse(202, {
      handoffId: 'handoff-1',
      targetRunId: 'run-1',
      artifactId: 'art-1',
      artifactRevision: 1,
      workbenchVersion: 4,
      replayed: false,
      status: 'SUBMITTED',
      failureCode: null,
    }));
    await confirmDeliveryHandoff(
      'wb-1',
      {
        candidateId: 'cand-1',
        candidateVersion: 0,
        expectedContextVersion: 0,
        targetStageInstanceIdentifier: 'stage-design',
        targetConversationGeneration: 1,
      },
      'idem-1',
      3,
    );
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/workbenches/wb-1/handoffs',
      expect.objectContaining({
        method: 'POST',
        headers: expect.objectContaining({
          'Idempotency-Key': 'idem-1',
          'If-Match': '3',
        }),
      }),
    );
  });

  it('posts candidate revision with If-Match candidate version', async () => {
    fetchMock.mockResolvedValue(jsonResponse(200, {
      candidateId: 'cand-2',
      version: 0,
      status: 'DRAFT',
    }));
    await reviseDeliveryCandidate(
      'wb-1',
      'cand-1',
      { canonicalJson: '{"goal":"x"}' },
      'idem-rev',
      0,
    );
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/workbenches/wb-1/deliveries/cand-1/revisions',
      expect.objectContaining({
        method: 'POST',
        headers: expect.objectContaining({
          'Idempotency-Key': 'idem-rev',
          'If-Match': '0',
        }),
      }),
    );
  });

  it('rejects empty idempotency key before fetch', async () => {
    await expect(confirmDeliveryHandoff(
      'wb-1',
      {
        candidateId: 'cand-1',
        candidateVersion: 0,
        expectedContextVersion: 0,
        targetStageInstanceIdentifier: 'stage-design',
        targetConversationGeneration: 1,
      },
      ' ',
      3,
    )).rejects.toThrow('Idempotency-Key is required');
    expect(fetchMock).not.toHaveBeenCalled();
  });
});
