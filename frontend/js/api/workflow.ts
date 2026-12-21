/**
 * API client for state-machine orchestration plans, resumable workflow SSE
 * streams, active Lanes, and admin Lane service registry endpoints.
 *
 * @author alex
 * @since 2026-12-20
 */

import { ApiError, deleteJson, fetchJson, postJson, putJson, query } from './client.js';
import { open as openSse } from '../lib/resumable-sse-client.js';
import {
  WORKFLOW_SSE_EVENTS,
  computeInboxBadgeCount,
  parseWorkflowSseEvent,
  type ClarificationAnswer,
  type WorkflowBucketFilter,
  type WorkflowCompleteResponse,
  type WorkflowCompletionMode,
  type WorkflowCreateRequest,
  type WorkflowCreateResponse,
  type WorkflowPlanDetail,
  type WorkflowPlanListResponse,
  type WorkflowResumeTargetState,
  type WorkflowSseEnvelope,
  type WorkflowTransitionResponse,
} from '../lib/workflow-inbox-state.js';
import type {
  LaneServiceImportRequest,
  LaneServiceImportResponse,
  LaneServiceProfileView,
  LaneServiceUpsertRequest,
  LaneSummaryView,
} from '../lib/lane-services.js';

export function listWorkflowPlans(params: {
  bucket?: WorkflowBucketFilter;
  limit?: number;
  scope?: 'mine' | 'all';
} = {}): Promise<WorkflowPlanListResponse> {
  const qs = query({
    bucket: params.bucket || 'ALL',
    limit: params.limit ?? 50,
    scope: params.scope || 'mine',
  });
  return fetchJson<WorkflowPlanListResponse>(`/api/orchestration/plans${qs}`);
}

export function createWorkflowPlan(payload: WorkflowCreateRequest): Promise<WorkflowCreateResponse> {
  return postJson<WorkflowCreateResponse>('/api/orchestration/plans', payload);
}

export function getWorkflowPlan(planId: string): Promise<WorkflowPlanDetail> {
  return fetchJson<WorkflowPlanDetail>(`/api/orchestration/plans/${encodeURIComponent(planId)}`);
}

export function submitWorkflowClarification(
  planId: string,
  payload: { expectedVersion: number; answers: ClarificationAnswer[] },
): Promise<WorkflowTransitionResponse> {
  return postJson<WorkflowTransitionResponse>(
    `/api/orchestration/plans/${encodeURIComponent(planId)}/clarifications`,
    payload,
  );
}

export function decideWorkflowDesign(
  planId: string,
  action: 'approve' | 'reject',
  payload: { expectedVersion: number; comment?: string; waitForConflictLanes?: boolean },
): Promise<WorkflowTransitionResponse> {
  return postJson<WorkflowTransitionResponse>(
    `/api/orchestration/plans/${encodeURIComponent(planId)}/design/${action}`,
    payload,
  );
}

export function resumeWorkflowIntervention(
  planId: string,
  payload: {
    expectedVersion: number;
    targetState: WorkflowResumeTargetState;
    guidance?: string;
    resetRetries?: boolean;
  },
): Promise<WorkflowTransitionResponse> {
  return postJson<WorkflowTransitionResponse>(
    `/api/orchestration/plans/${encodeURIComponent(planId)}/interventions/resume`,
    payload,
  );
}

export function completeWorkflowPlan(
  planId: string,
  payload: {
    expectedVersion: number;
    mode: WorkflowCompletionMode;
    releaseLane?: boolean;
    comment?: string;
  },
): Promise<WorkflowCompleteResponse> {
  return postJson<WorkflowCompleteResponse>(
    `/api/orchestration/plans/${encodeURIComponent(planId)}/complete`,
    payload,
  );
}

export function cancelWorkflowPlan(
  planId: string,
  payload: { expectedVersion?: number | null; releaseLane?: boolean; reason?: string } = {},
): Promise<WorkflowTransitionResponse> {
  return postJson<WorkflowTransitionResponse>(
    `/api/orchestration/plans/${encodeURIComponent(planId)}/cancel`,
    payload,
  );
}

export interface WorkflowStreamHandle {
  close(): void;
  readonly lastEventId: string;
}

export function openWorkflowPlanStream(
  planId: string,
  options: {
    lastEventId?: number;
    onEvent: (envelope: WorkflowSseEnvelope) => void;
    onStatusChange?: (status: 'open' | 'reconnecting' | 'error') => void;
  },
): WorkflowStreamHandle {
  return connectWorkflowStream(
    `/api/orchestration/plans/${encodeURIComponent(planId)}/stream`,
    options,
  );
}

export function openWorkflowInboxStream(options: {
  lastEventId?: number;
  onEvent: (envelope: WorkflowSseEnvelope) => void;
  onStatusChange?: (status: 'open' | 'reconnecting' | 'error') => void;
}): WorkflowStreamHandle {
  return connectWorkflowStream('/api/orchestration/inbox/stream', options);
}

function connectWorkflowStream(
  url: string,
  options: {
    lastEventId?: number;
    onEvent: (envelope: WorkflowSseEnvelope) => void;
    onStatusChange?: (status: 'open' | 'reconnecting' | 'error') => void;
  },
): WorkflowStreamHandle {
  const client = openSse(url, { after: options.lastEventId || 0 });
  for (const eventName of WORKFLOW_SSE_EVENTS) {
    client.addEventListener(eventName, (event) => {
      options.onStatusChange?.('open');
      const envelope = parseWorkflowSseEvent(eventName, event.data, event.lastEventId);
      if (envelope) {
        options.onEvent(envelope);
      }
    });
  }
  client.addEventListener('reconnecting', () => options.onStatusChange?.('reconnecting'));
  client.addEventListener('fatal', () => options.onStatusChange?.('error'));
  client.addEventListener('unauthorized', () => options.onStatusChange?.('error'));
  return {
    close: () => client.close(),
    get lastEventId() {
      return client.lastEventId;
    },
  };
}

export async function probeWorkflowInboxBadge(): Promise<{
  available: boolean;
  count: number;
}> {
  try {
    const res = await listWorkflowPlans({ bucket: 'ALL', limit: 1 });
    return {
      available: true,
      count: computeInboxBadgeCount(res?.counts),
    };
  } catch (err) {
    if (err instanceof ApiError && (err.status === 404 || err.status === 503 || err.status === 401)) {
      return { available: false, count: 0 };
    }
    return { available: false, count: 0 };
  }
}

export function listLanes(): Promise<LaneSummaryView[]> {
  return fetchJson<LaneSummaryView[]>('/api/orchestration/lanes');
}

export function releaseLane(laneId: string, force = false): Promise<LaneSummaryView> {
  return postJson<LaneSummaryView>(
    `/api/orchestration/lanes/${encodeURIComponent(laneId)}/release`,
    { force },
  );
}

export async function listAdminLaneServices(): Promise<LaneServiceProfileView[]> {
  const res = await fetchJson<LaneServiceProfileView[] | { services?: LaneServiceProfileView[] }>(
    '/api/admin/lane-services',
  );
  if (Array.isArray(res)) return res;
  return Array.isArray(res?.services) ? res.services : [];
}

export function createAdminLaneService(
  payload: LaneServiceUpsertRequest,
): Promise<LaneServiceProfileView> {
  return postJson<LaneServiceProfileView>('/api/admin/lane-services', payload);
}

export function updateAdminLaneService(
  serviceId: string,
  payload: LaneServiceUpsertRequest,
): Promise<LaneServiceProfileView> {
  return putJson<LaneServiceProfileView>(
    `/api/admin/lane-services/${encodeURIComponent(serviceId)}`,
    payload,
  );
}

export function deleteAdminLaneService(serviceId: string): Promise<void> {
  return deleteJson<void>(`/api/admin/lane-services/${encodeURIComponent(serviceId)}`);
}

export function importAdminLaneServices(
  payload: LaneServiceImportRequest,
): Promise<LaneServiceImportResponse> {
  return postJson<LaneServiceImportResponse>('/api/admin/lane-services/import', payload);
}
