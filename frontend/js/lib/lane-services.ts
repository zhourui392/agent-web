/**
 * Pure validation, port-offset helpers, services.json import preview parser,
 * and active Lane presentation utilities for the admin Lane Services page.
 *
 * @author alex
 * @since 2026-12-20
 */

import type { TagTone } from './delegation-state.js';

export type LaneServiceKind = 'java' | 'node' | 'frontend' | 'generic';

export type LaneStatus =
  | 'PROVISIONING'
  | 'ACTIVE'
  | 'INTEGRATING'
  | 'RELEASING'
  | 'RELEASED'
  | 'FAILED_ROLLBACK';

export interface LaneServiceProfileView {
  serviceId: string;
  displayName: string;
  kind: LaneServiceKind;
  repoPath: string;
  baseBranch: string;
  portBase?: number | null;
  envFile?: string | null;
  envTemplates: Record<string, string>;
  shellEnvTemplates: Record<string, string>;
  l0Checks: string[];
  l1Checks: string[];
  l2Checks: string[];
  sharedEnvKey?: string | null;
  enabled: boolean;
  createdAt?: number;
  updatedAt?: number;
}

export interface LaneServiceFormDraft {
  serviceId: string;
  displayName: string;
  kind: LaneServiceKind;
  repoPath: string;
  baseBranch: string;
  portBase: number | null;
  envFile: string;
  envTemplatesText: string;
  shellEnvTemplatesText: string;
  l0ChecksText: string;
  l1ChecksText: string;
  l2ChecksText: string;
  sharedEnvKey: string;
  enabled: boolean;
}

export interface LaneServiceUpsertRequest {
  serviceId: string;
  displayName: string;
  kind: LaneServiceKind;
  repoPath: string;
  baseBranch: string;
  portBase: number | null;
  envFile: string | null;
  envTemplates: Record<string, string>;
  shellEnvTemplates: Record<string, string>;
  l0Checks: string[];
  l1Checks: string[];
  l2Checks: string[];
  sharedEnvKey: string | null;
  enabled: boolean;
}

export interface LaneServiceImportRequest {
  servicesJsonPath?: string | null;
  servicesJsonContent?: string | null;
}

export interface LaneServiceImportResponse {
  imported: number;
  updated: number;
  warnings?: string[];
  services?: LaneServiceProfileView[];
}

export interface LaneSummaryView {
  laneId: string;
  planId: string;
  slot: number;
  vibeTag: string;
  status: LaneStatus | string;
  allocatedPorts: Record<string, number>;
  errorMessage?: string | null;
  createdAt?: number;
  updatedAt?: number;
  ownerUserId?: string;
}

export interface ServicesJsonPreviewEntry {
  serviceId: string;
  displayName: string;
  kind: LaneServiceKind;
  repoPath: string;
  baseBranch: string;
  portBase: number | null;
  envTemplates: Record<string, string>;
  shellEnvTemplates: Record<string, string>;
}

export interface ServicesJsonPreview {
  valid: boolean;
  entries: ServicesJsonPreviewEntry[];
  warnings: string[];
  errors: string[];
}

const ACTIVE_LANE_STATUSES = new Set<string>([
  'PROVISIONING',
  'ACTIVE',
  'INTEGRATING',
  'RELEASING',
]);

const PORT_REF_RE = /\{port:([^}]+)\}/g;

export function createEmptyServiceDraft(): LaneServiceFormDraft {
  return {
    serviceId: '',
    displayName: '',
    kind: 'generic',
    repoPath: '',
    baseBranch: 'master',
    portBase: null,
    envFile: '',
    envTemplatesText: '{}',
    shellEnvTemplatesText: '{}',
    l0ChecksText: '',
    l1ChecksText: '',
    l2ChecksText: '',
    sharedEnvKey: '',
    enabled: true,
  };
}

export function serviceProfileToDraft(profile: LaneServiceProfileView): LaneServiceFormDraft {
  return {
    serviceId: profile.serviceId || '',
    displayName: profile.displayName || profile.serviceId || '',
    kind: normalizeKind(profile.kind),
    repoPath: profile.repoPath || '',
    baseBranch: profile.baseBranch || 'master',
    portBase: typeof profile.portBase === 'number' ? profile.portBase : null,
    envFile: profile.envFile || '',
    envTemplatesText: JSON.stringify(profile.envTemplates || {}, null, 2),
    shellEnvTemplatesText: JSON.stringify(profile.shellEnvTemplates || {}, null, 2),
    l0ChecksText: (profile.l0Checks || []).join('\n'),
    l1ChecksText: (profile.l1Checks || []).join('\n'),
    l2ChecksText: (profile.l2Checks || []).join('\n'),
    sharedEnvKey: profile.sharedEnvKey || '',
    enabled: profile.enabled !== false,
  };
}

export function validateServiceDraft(draft: LaneServiceFormDraft): {
  valid: boolean;
  errors: Record<string, string>;
  request?: LaneServiceUpsertRequest;
} {
  const errors: Record<string, string> = {};
  const serviceId = (draft.serviceId || '').trim();
  const displayName = (draft.displayName || '').trim();
  const repoPath = (draft.repoPath || '').trim();
  const baseBranch = (draft.baseBranch || '').trim();

  if (!serviceId) errors.serviceId = '请输入服务唯一标识';
  else if (!/^[a-zA-Z0-9._-]+$/.test(serviceId)) errors.serviceId = '仅支持字母、数字、点、下划线和连字符';

  if (!displayName) errors.displayName = '请输入展示名称';

  if (!repoPath) errors.repoPath = '请输入主仓库绝对路径';
  else if (!repoPath.startsWith('/')) errors.repoPath = '主仓库路径必须为绝对路径（以 / 开头）';

  if (!baseBranch) errors.baseBranch = '请输入默认基准分支';

  let portBase: number | null = null;
  if (draft.portBase !== null && draft.portBase !== undefined && String(draft.portBase) !== '') {
    const parsedPort = Number(draft.portBase);
    if (!Number.isInteger(parsedPort) || parsedPort < 1 || parsedPort > 65535) {
      errors.portBase = '基准端口须为 1–65535 的整数';
    } else {
      portBase = parsedPort;
    }
  }

  const envParsed = parseStringMapJson(draft.envTemplatesText);
  if (!envParsed.ok) errors.envTemplatesText = envParsed.error;

  const shellParsed = parseStringMapJson(draft.shellEnvTemplatesText);
  if (!shellParsed.ok) errors.shellEnvTemplatesText = shellParsed.error;

  if (Object.keys(errors).length > 0) {
    return { valid: false, errors };
  }

  return {
    valid: true,
    errors,
    request: {
      serviceId,
      displayName,
      kind: normalizeKind(draft.kind),
      repoPath,
      baseBranch,
      portBase,
      envFile: (draft.envFile || '').trim() || null,
      envTemplates: envParsed.ok ? envParsed.value : {},
      shellEnvTemplates: shellParsed.ok ? shellParsed.value : {},
      l0Checks: parseCheckLines(draft.l0ChecksText),
      l1Checks: parseCheckLines(draft.l1ChecksText),
      l2Checks: parseCheckLines(draft.l2ChecksText),
      sharedEnvKey: (draft.sharedEnvKey || '').trim() || null,
      enabled: Boolean(draft.enabled),
    },
  };
}

export function computeOffsetPort(portBase: number | null | undefined, slot: number): number | null {
  if (typeof portBase !== 'number' || !Number.isFinite(portBase)) return null;
  return portBase + slot * 10;
}

export function detectPortBaseModuloCollisions(
  services: ReadonlyArray<{ serviceId: string; portBase?: number | null; enabled?: boolean }>,
): string[] {
  const byMod = new Map<number, string[]>();
  for (const svc of services) {
    if (svc.enabled === false) continue;
    if (typeof svc.portBase !== 'number' || !Number.isFinite(svc.portBase)) continue;
    const mod = ((Math.trunc(svc.portBase) % 10) + 10) % 10;
    const list = byMod.get(mod) || [];
    list.push(svc.serviceId);
    byMod.set(mod, list);
  }
  const warnings: string[] = [];
  for (const [mod, ids] of byMod.entries()) {
    if (ids.length > 1) {
      warnings.push(`端口个位 ${mod} 冲突：${ids.join('、')}（按 slot*10 偏移时请确认段距不重叠）`);
    }
  }
  return warnings;
}

export function parseServicesJsonPreview(rawText: string): ServicesJsonPreview {
  const trimmed = (rawText || '').trim();
  if (!trimmed) {
    return { valid: false, entries: [], warnings: [], errors: ['请粘贴 services.json 内容'] };
  }
  let parsed: unknown;
  try {
    parsed = JSON.parse(trimmed);
  } catch (err) {
    return {
      valid: false,
      entries: [],
      warnings: [],
      errors: [`JSON 解析失败：${err instanceof Error ? err.message : String(err)}`],
    };
  }

  const rawRecords = extractRawServiceRecords(parsed);
  if (!rawRecords) {
    return {
      valid: false,
      entries: [],
      warnings: [],
      errors: ['不支持的 services.json 结构，需为数组、{ services: [...] } 或以服务 ID 为键的对象'],
    };
  }

  const entries: ServicesJsonPreviewEntry[] = [];
  const errors: string[] = [];
  const warnings: string[] = [];
  const seenIds = new Set<string>();

  for (const [fallbackId, raw] of rawRecords) {
    if (!raw || typeof raw !== 'object' || Array.isArray(raw)) {
      warnings.push(`跳过无效条目：${fallbackId || '(empty)'}`);
      continue;
    }
    const obj = raw as Record<string, unknown>;
    const serviceId = String(obj.serviceId ?? obj.id ?? fallbackId ?? '').trim();
    const repoPath = String(obj.repoPath ?? obj.repo_path ?? obj.path ?? '').trim();
    const baseBranch = String(obj.baseBranch ?? obj.base_branch ?? 'master').trim();
    const displayName = String(obj.displayName ?? obj.display_name ?? obj.name ?? serviceId).trim();
    const rawPort = obj.portBase ?? obj.port_base ?? obj.port;
    const portBase = typeof rawPort === 'number' && Number.isFinite(rawPort) ? Math.trunc(rawPort) : null;

    if (!serviceId) {
      warnings.push('存在缺少 serviceId/id 的条目，已跳过');
      continue;
    }
    if (seenIds.has(serviceId)) {
      warnings.push(`存在重复服务 ID：${serviceId}`);
      continue;
    }
    if (!repoPath || !repoPath.startsWith('/')) {
      warnings.push(`服务 ${serviceId} 的 repoPath 非绝对路径，服务端可能拒绝导入`);
    }
    seenIds.add(serviceId);
    entries.push({
      serviceId,
      displayName: displayName || serviceId,
      kind: normalizeKind(obj.kind),
      repoPath,
      baseBranch: baseBranch || 'master',
      portBase,
      envTemplates: toStringMap(obj.envTemplates ?? obj.env_templates),
      shellEnvTemplates: toStringMap(obj.shellEnvTemplates ?? obj.shell_env_templates),
    });
  }

  if (entries.length === 0) {
    errors.push('未解析到有效的服务配置条目');
  }

  // Missing port reference check
  const knownPortIds = new Set(entries.filter((e) => e.portBase != null).map((e) => e.serviceId));
  for (const entry of entries) {
    const allTemplates = { ...entry.envTemplates, ...entry.shellEnvTemplates };
    for (const [envKey, template] of Object.entries(allTemplates)) {
      PORT_REF_RE.lastIndex = 0;
      let match: RegExpExecArray | null;
      while ((match = PORT_REF_RE.exec(template)) !== null) {
        const refId = match[1].trim();
        if (refId && !knownPortIds.has(refId)) {
          warnings.push(`服务 ${entry.serviceId} 的变量 ${envKey} 引用了未定义端口的服务 ${refId}，导入时可能被跳过`);
        }
      }
    }
  }

  warnings.push(...detectPortBaseModuloCollisions(entries.map((e) => ({
    serviceId: e.serviceId,
    portBase: e.portBase,
    enabled: true,
  }))));

  return { valid: errors.length === 0, entries, warnings, errors };
}

export function laneStatusMeta(status: LaneStatus | string): { label: string; tone: TagTone } {
  switch (String(status || '').toUpperCase()) {
    case 'PROVISIONING': return { label: '初始化中', tone: 'warning' };
    case 'ACTIVE': return { label: '运行中', tone: 'success' };
    case 'INTEGRATING': return { label: '合入中', tone: 'primary' };
    case 'RELEASING': return { label: '释放中', tone: 'warning' };
    case 'RELEASED': return { label: '已释放', tone: 'info' };
    case 'FAILED_ROLLBACK': return { label: '回滚失败', tone: 'danger' };
    default: return { label: String(status || '未知'), tone: 'info' };
  }
}

export function isActiveLaneStatus(status: LaneStatus | string): boolean {
  return ACTIVE_LANE_STATUSES.has(String(status || '').toUpperCase());
}

export function canReleaseLane(status: LaneStatus | string, isAdmin: boolean): boolean {
  const normalized = String(status || '').toUpperCase();
  if (normalized === 'RELEASED') return false;
  if (isAdmin) return true;
  return normalized === 'ACTIVE' || normalized === 'FAILED_ROLLBACK';
}

export function formatAllocatedPorts(
  allocatedPorts: Record<string, number> | null | undefined,
): Array<{ serviceId: string; port: number }> {
  if (!allocatedPorts || typeof allocatedPorts !== 'object') return [];
  return Object.entries(allocatedPorts)
    .filter(([, port]) => typeof port === 'number' && Number.isFinite(port))
    .map(([serviceId, port]) => ({ serviceId, port }))
    .sort((a, b) => a.serviceId.localeCompare(b.serviceId));
}

function normalizeKind(raw: unknown): LaneServiceKind {
  switch (String(raw || '').toLowerCase()) {
    case 'java': return 'java';
    case 'node': return 'node';
    case 'frontend': return 'frontend';
    default: return 'generic';
  }
}

function parseCheckLines(raw: string): string[] {
  return (raw || '')
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter(Boolean);
}

function parseStringMapJson(
  raw: string,
): { ok: true; value: Record<string, string> } | { ok: false; error: string } {
  const trimmed = (raw || '').trim();
  if (!trimmed) return { ok: true, value: {} };
  try {
    const parsed = JSON.parse(trimmed);
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      return { ok: false, error: '需为 JSON 对象（例如 {"KEY":"{tag}"}）' };
    }
    const result: Record<string, string> = {};
    for (const [k, v] of Object.entries(parsed)) {
      result[k] = v == null ? '' : String(v);
    }
    return { ok: true, value: result };
  } catch {
    return { ok: false, error: 'JSON 格式非法' };
  }
}

function toStringMap(raw: unknown): Record<string, string> {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return {};
  const result: Record<string, string> = {};
  for (const [k, v] of Object.entries(raw as Record<string, unknown>)) {
    result[k] = v == null ? '' : String(v);
  }
  return result;
}

function extractRawServiceRecords(parsed: unknown): Array<[string, unknown]> | null {
  if (Array.isArray(parsed)) {
    return parsed.map((item) => ['', item]);
  }
  if (!parsed || typeof parsed !== 'object') return null;
  const obj = parsed as Record<string, unknown>;
  if (Array.isArray(obj.services)) {
    return obj.services.map((item) => ['', item]);
  }
  if (obj.services && typeof obj.services === 'object' && !Array.isArray(obj.services)) {
    return Object.entries(obj.services as Record<string, unknown>);
  }
  return Object.entries(obj);
}
