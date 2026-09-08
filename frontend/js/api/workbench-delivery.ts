/**
 * Workbench 托管交付与交接 Owner API 客户端。
 *
 * @author alex
 * @since 2026-09-08
 */
import { fetchJson, query } from './client';
import type { WorkbenchRunMode } from '../lib/workbench-run-state';

export type DeliveryCandidateStatus = 'DRAFT' | 'PUBLISHED' | 'SUPERSEDED' | string;

export interface DeliveryCandidateView {
  candidateId: string;
  artifactId: string;
  contractId: string;
  title: string;
  summary: string;
  canonicalJson: string;
  markdownProjection: string;
  contentHash: string;
  status: DeliveryCandidateStatus;
  version: number;
  sourceRunId: string;
  sourceStageInstanceIdentifier: string;
}

export interface DeliveryListResponse {
  items: DeliveryCandidateView[];
  nextCursor: string | null;
  contextVersion: number;
}

export interface ConfirmHandoffRequest {
  candidateId: string;
  candidateVersion: number;
  expectedContextVersion: number;
  targetStageInstanceIdentifier: string;
  targetConversationGeneration: number;
  runMode?: WorkbenchRunMode;
}

export interface DeliveryHandoffView {
  handoffId: string;
  targetRunId: string;
  artifactId: string;
  artifactRevision: number;
  workbenchVersion: number;
  replayed: boolean;
  status: string;
  failureCode: string | null;
}

export interface DeliveryRevisionView {
  artifactId: string;
  revision: number;
  contractId: string;
  title: string;
  summary: string;
  canonicalJson: string;
  markdownProjection: string;
  contentHash: string;
  confirmedByOwnerId: string;
  confirmedByOwnerName: string;
  confirmedAtEpochMillis: number;
}

function workbenchBase(workbenchId: string): string {
  return `/api/workbenches/${encodeURIComponent(workbenchId)}`;
}

export function listStageDeliveries(
  workbenchId: string,
  stageInstanceIdentifier: string,
  limit = 20,
): Promise<DeliveryListResponse> {
  return fetchJson<DeliveryListResponse>(
    `${workbenchBase(workbenchId)}/stages/`
      + `${encodeURIComponent(stageInstanceIdentifier)}/deliveries`
      + query({ limit }),
  );
}

export function getDeliveryCandidate(
  workbenchId: string,
  candidateId: string,
): Promise<DeliveryCandidateView> {
  return fetchJson<DeliveryCandidateView>(
    `${workbenchBase(workbenchId)}/deliveries/${encodeURIComponent(candidateId)}`,
  );
}

export interface ReviseDeliveryCandidateRequest {
  canonicalJson: string;
  title?: string;
  summary?: string;
}

export function reviseDeliveryCandidate(
  workbenchId: string,
  candidateId: string,
  request: ReviseDeliveryCandidateRequest,
  idempotencyKey: string,
  expectedCandidateVersion: number,
): Promise<DeliveryCandidateView> {
  if (!idempotencyKey || !idempotencyKey.trim()) {
    return Promise.reject(new Error('Idempotency-Key is required'));
  }
  return fetchJson<DeliveryCandidateView>(
    `${workbenchBase(workbenchId)}/deliveries/`
      + `${encodeURIComponent(candidateId)}/revisions`,
    {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'Idempotency-Key': idempotencyKey,
        'If-Match': String(expectedCandidateVersion),
      },
      body: JSON.stringify(request),
    },
  );
}

export function confirmDeliveryHandoff(
  workbenchId: string,
  request: ConfirmHandoffRequest,
  idempotencyKey: string,
  expectedWorkbenchVersion: number,
): Promise<DeliveryHandoffView> {
  if (!idempotencyKey || !idempotencyKey.trim()) {
    return Promise.reject(new Error('Idempotency-Key is required'));
  }
  return fetchJson<DeliveryHandoffView>(
    `${workbenchBase(workbenchId)}/handoffs`,
    {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'Idempotency-Key': idempotencyKey,
        'If-Match': String(expectedWorkbenchVersion),
      },
      body: JSON.stringify(request),
    },
  );
}

export function getDeliveryHandoff(
  workbenchId: string,
  handoffId: string,
): Promise<DeliveryHandoffView> {
  return fetchJson<DeliveryHandoffView>(
    `${workbenchBase(workbenchId)}/handoffs/${encodeURIComponent(handoffId)}`,
  );
}

export function getArtifactRevision(
  workbenchId: string,
  artifactId: string,
  revision: number,
): Promise<DeliveryRevisionView> {
  return fetchJson<DeliveryRevisionView>(
    `${workbenchBase(workbenchId)}/artifacts/`
      + `${encodeURIComponent(artifactId)}/revisions/${revision}`,
  );
}
