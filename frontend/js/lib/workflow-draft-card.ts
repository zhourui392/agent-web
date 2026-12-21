/**
 * 解析对话正文中由模型输出的 `workflow-plan-draft` 围栏代码块，
 * 并在用户确认时组装为 `POST /api/orchestration/plans` 请求载荷。
 *
 * @author alex
 * @since 2026-12-21
 */

import type {
  WorkflowCreateRequest,
  WorkflowHitlPolicy,
} from './workflow-inbox-state.js';

export interface WorkflowDraftCardData {
  clientRequestId: string;
  title: string;
  requirementText: string;
  workspaceRoot: string;
  targetServices: string[];
  hitlPolicy: WorkflowHitlPolicy;
  forceDesign: boolean;
  rationale: string;
}

export type TextOrDraftPart =
  | { type: 'text'; key: string; content: string }
  | { type: 'draft'; key: string; draft: WorkflowDraftCardData };

const DRAFT_FENCE_RE = /```workflow-plan-draft[ \t]*\r?\n([\s\S]*?)```/g;
const MAX_TITLE_LENGTH = 120;
const MAX_REQUIREMENT_LENGTH = 8000;
const MAX_RATIONALE_LENGTH = 500;

export function hasWorkflowDraftBlock(text: string | null | undefined): boolean {
  return Boolean(text && text.includes('```workflow-plan-draft'));
}

export function splitTextWithWorkflowDrafts(
  text: string | null | undefined,
  keyPrefix = 'part',
): TextOrDraftPart[] {
  if (!text) return [];
  if (!hasWorkflowDraftBlock(text)) {
    return [{ type: 'text', key: `${keyPrefix}-t0`, content: text }];
  }

  const parts: TextOrDraftPart[] = [];
  let lastIndex = 0;
  let draftIndex = 0;
  DRAFT_FENCE_RE.lastIndex = 0;
  let match: RegExpExecArray | null = DRAFT_FENCE_RE.exec(text);

  while (match !== null) {
    const rawJson = match[1]?.trim() || '';
    const parsed = parseDraftJson(rawJson);
    const fallbackId = buildFallbackClientRequestId(keyPrefix, draftIndex);
    const draft = parsed ? normalizeWorkflowDraft(parsed, fallbackId) : null;

    if (!draft) {
      match = DRAFT_FENCE_RE.exec(text);
      continue;
    }

    if (match.index > lastIndex) {
      const before = text.slice(lastIndex, match.index);
      if (before) {
        parts.push({ type: 'text', key: `${keyPrefix}-t${parts.length}`, content: before });
      }
    }
    parts.push({ type: 'draft', key: `${keyPrefix}-d${draftIndex}`, draft });
    draftIndex += 1;
    lastIndex = match.index + match[0].length;
    match = DRAFT_FENCE_RE.exec(text);
  }

  if (lastIndex < text.length) {
    parts.push({ type: 'text', key: `${keyPrefix}-t${parts.length}`, content: text.slice(lastIndex) });
  }
  return parts.length > 0 ? parts : [{ type: 'text', key: `${keyPrefix}-t0`, content: text }];
}

export function normalizeWorkflowDraft(
  raw: unknown,
  fallbackClientRequestId: string,
): WorkflowDraftCardData | null {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) {
    return null;
  }
  const obj = raw as Record<string, unknown>;
  const root = obj.draft && typeof obj.draft === 'object' && !Array.isArray(obj.draft)
    ? (obj.draft as Record<string, unknown>)
    : obj;

  const title = readText(root.title).slice(0, MAX_TITLE_LENGTH);
  const requirementText = readText(root.requirementText ?? root.requirement_text)
    .slice(0, MAX_REQUIREMENT_LENGTH);
  if (!title || !requirementText) {
    return null;
  }

  const clientRequestId = readText(root.clientRequestId ?? root.client_request_id)
    || fallbackClientRequestId;
  const workspaceRoot = readText(root.workspaceRoot ?? root.workspace_root);
  const targetServices = normalizeServices(root.targetServices ?? root.target_services);
  const hitlPolicy = normalizeHitlPolicy(root.hitlPolicy ?? root.hitl_policy);
  const forceDesign = Boolean(root.forceDesign ?? root.force_design);
  const rationale = readText(root.rationale).slice(0, MAX_RATIONALE_LENGTH);

  return {
    clientRequestId,
    title,
    requirementText,
    workspaceRoot,
    targetServices,
    hitlPolicy,
    forceDesign,
    rationale,
  };
}

export function buildCreateRequestFromDraft(
  draft: WorkflowDraftCardData,
  fallbackWorkspaceRoot?: string,
  sourceSessionId?: string,
): WorkflowCreateRequest {
  const workspaceRoot = draft.workspaceRoot.trim() || (fallbackWorkspaceRoot || '').trim();
  return {
    title: draft.title.trim(),
    requirementText: draft.requirementText.trim(),
    workspaceRoot: workspaceRoot || undefined,
    targetServices: normalizeServices(draft.targetServices),
    hitlPolicy: draft.hitlPolicy,
    forceDesign: Boolean(draft.forceDesign),
    sourceSessionId: sourceSessionId?.trim() || undefined,
    clientRequestId: draft.clientRequestId.trim(),
  };
}

function parseDraftJson(raw: string): unknown | null {
  if (!raw) return null;
  try {
    return JSON.parse(raw);
  } catch {
    return null;
  }
}

function normalizeServices(value: unknown): string[] {
  if (!Array.isArray(value)) return [];
  const seen = new Set<string>();
  for (const item of value) {
    const trimmed = readText(item);
    if (trimmed) seen.add(trimmed);
  }
  return Array.from(seen);
}

function normalizeHitlPolicy(value: unknown): WorkflowHitlPolicy {
  const upper = readText(value).toUpperCase();
  if (upper === 'AUTO' || upper === 'CONSERVATIVE' || upper === 'TIERED') {
    return upper;
  }
  return 'TIERED';
}

function readText(value: unknown): string {
  return typeof value === 'string' ? value.trim() : '';
}

function buildFallbackClientRequestId(keyPrefix: string, draftIndex: number): string {
  const sanitized = keyPrefix.replace(/[^a-zA-Z0-9_-]/g, '-').slice(0, 64);
  return `chat-draft-${sanitized}-${draftIndex}`;
}
