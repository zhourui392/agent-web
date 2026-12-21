/**
 * 管理员子 agent 配置 API 客户端。
 *
 * @author alex
 * @since 2026-11-07
 */

export interface SubAgentCapabilityInput {
  identifier: string;
  version: string;
  required: boolean;
}

export interface SubAgentHookInput {
  identifier: string;
  event: string;
  matcher: string;
  timeoutSeconds: number;
  script: string;
}

export type SubAgentRuntimeType = 'CODEX' | 'ANTIGRAVITY';

export type SubAgentWorkspaceAccess = 'READ_ONLY' | 'ISOLATED_WRITE' | 'INHERIT_YOLO';

export interface SubAgentAdminInput {
  agentType: SubAgentRuntimeType;
  mentionName: string;
  displayName: string;
  description: string;
  model: string;
  reasoningEffort: string;
  contextWindowTokens: number | null;
  workspaceAccess: SubAgentWorkspaceAccess;
  skills: SubAgentCapabilityInput[];
  mcpServers: SubAgentCapabilityInput[];
  hooks: SubAgentHookInput[];
  globalPrompt: string;
}

export interface SubAgentRevisionView {
  revision: number;
  configHash: string;
  publishedBy: string;
  publishedAt: string;
}

export interface SubAgentAdminView extends SubAgentAdminInput {
  id: string;
  enabled: boolean;
  version: number;
  publishedRevision: number | null;
  configHash: string | null;
  allowedUserIds: string[];
  revisions: SubAgentRevisionView[];
  createdAt: string;
  updatedAt: string;
}

export interface SubAgentValidationView {
  valid: boolean;
  localConfiguration: 'PASSED';
  archivedCapabilities: 'PASSED';
  agentType: SubAgentRuntimeType;
  runtime: 'LOCAL_CLI';
}

const BASE_URL = '/api/admin/sub-agents';

export class SubAgentAdminApiError extends Error {
  readonly status: number;

  constructor(status: number, message: string) {
    super(message);
    this.name = 'SubAgentAdminApiError';
    this.status = status;
  }
}

export function createSubAgentAdminApi(fetchFn: typeof fetch = globalThis.fetch.bind(globalThis)) {
  async function request<T>(url: string, init: RequestInit = {}): Promise<T> {
    const response = await fetchFn(url, {
      credentials: 'same-origin',
      ...init,
      headers: {
        Accept: 'application/json',
        ...(init.body ? { 'Content-Type': 'application/json' } : {}),
        ...(init.headers ?? {}),
      },
    });
    if (response.ok && response.status === 204) {
      return undefined as T;
    }
    const body = await response.json().catch(() => null) as unknown;
    if (!response.ok) {
      const message = isRecord(body)
        ? String(body.message ?? body.error ?? `HTTP ${response.status}`)
        : `HTTP ${response.status}`;
      throw new SubAgentAdminApiError(response.status, message);
    }
    return body as T;
  }

  return {
    list(): Promise<SubAgentAdminView[]> {
      return request<SubAgentAdminView[]>(BASE_URL);
    },
    create(input: SubAgentAdminInput): Promise<SubAgentAdminView> {
      return request<SubAgentAdminView>(BASE_URL, {
        method: 'POST',
        body: JSON.stringify(input),
      });
    },
    saveDraft(id: string, version: number, input: SubAgentAdminInput): Promise<SubAgentAdminView> {
      return request<SubAgentAdminView>(`${BASE_URL}/${encodeURIComponent(id)}/draft`, {
        method: 'PUT',
        headers: { 'If-Match': String(version) },
        body: JSON.stringify(input),
      });
    },
    validate(id: string): Promise<SubAgentValidationView> {
      return request<SubAgentValidationView>(`${BASE_URL}/${encodeURIComponent(id)}/validate`, {
        method: 'POST',
      });
    },
    publish(id: string, version: number): Promise<SubAgentAdminView> {
      return request<SubAgentAdminView>(`${BASE_URL}/${encodeURIComponent(id)}/publish`, {
        method: 'POST',
        headers: { 'If-Match': String(version) },
      });
    },
    setEnabled(id: string, version: number, enabled: boolean): Promise<SubAgentAdminView> {
      return request<SubAgentAdminView>(
        `${BASE_URL}/${encodeURIComponent(id)}/${enabled ? 'enable' : 'disable'}`,
        { method: 'POST', headers: { 'If-Match': String(version) } },
      );
    },
    replaceGrants(id: string, version: number, userIds: string[]): Promise<SubAgentAdminView> {
      return request<SubAgentAdminView>(`${BASE_URL}/${encodeURIComponent(id)}/grants`, {
        method: 'PUT',
        headers: { 'If-Match': String(version) },
        body: JSON.stringify({ userIds }),
      });
    },
    remove(id: string, version: number): Promise<void> {
      return request<void>(`${BASE_URL}/${encodeURIComponent(id)}`, {
        method: 'DELETE',
        headers: { 'If-Match': String(version) },
      });
    },
  };
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}
